package com.kai.ros.concurrencysandbox.payment.service;

import com.kai.ros.concurrencysandbox.payment.client.MockBankGatewayClient;
import com.kai.ros.concurrencysandbox.payment.client.MockBankGatewayClient.BankResponse;
import com.kai.ros.concurrencysandbox.payment.entity.PaymentOrder;
import com.kai.ros.concurrencysandbox.payment.entity.PaymentStatus;
import com.kai.ros.concurrencysandbox.payment.repository.PaymentOrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

@Slf4j
@Service
@RequiredArgsConstructor
public class PaymentService {

    private static final int MAX_RECONCILE_RETRIES = 3;

    private final PaymentOrderRepository orderRepository;
    private final MockBankGatewayClient bankClient;
    private final PaymentOrderTxService paymentOrderTxService;

    /**
     * 1. 發起扣款主流程不加 @Transactional，是避免銀行 API 卡住占用 DB 連線(不占用資料庫連線池，單純等待銀行回應或超時)。
     */
    public PaymentOrder createAndPay(String userId, BigDecimal amount) {
        String orderNo = "ORD_" + UUID.randomUUID().toString().substring(0, 12).toUpperCase();

        // Step 1: 先建立訂單並推進為 PENDING 落庫（短交易，立刻釋放 DB 連線）
        PaymentOrder order = paymentOrderTxService.initPendingOrder(orderNo, userId, amount);

        // Step 2: 呼叫外部銀行扣款 API（用 try-catch 攔截超時或網路例外）
        try {
            BankResponse response = bankClient.charge(orderNo, userId, amount);

            // TODO 1: 根據 response.status()（"SUCCESS" 或 "FAILED"），
            // 根據銀行回應或超時例外，呼叫原子更新 compareAndSetStatus 方法推進狀態（PENDING -> SUCCESS 或 PENDING -> FAILED）。
            // 提示：若非 SUCCESS 也非 FAILED（例如銀行直接回 PENDING），則維持 PENDING 等待排程對帳
            switch (response.status()) {
                case "SUCCESS" -> paymentOrderTxService.transitStatus(
                        orderNo, PaymentStatus.PENDING, PaymentStatus.SUCCESS, response.bankTxId(), null);
                case "FAILED" -> paymentOrderTxService.transitStatus(
                        orderNo, PaymentStatus.PENDING, PaymentStatus.FAILED, response.bankTxId(), response.message());
                default ->
                        log.info("訂單 [{}] 銀行回覆狀態為 {}，維持 PENDING 等待排程對帳", orderNo, response.status());
            }

        } catch (Exception ex) {
            // TODO 2: 發生網路超時（SocketTimeoutException）或未知連線異常！
            // 絕對不能直接把訂單改成 FAILED！
            // 記錄 warn log，讓訂單保持 PENDING 狀態，交由後續背景排程對帳補償，直到有確定狀態才 update
            log.warn("訂單 [{}] 呼叫銀行 API 發生異常，維持 PENDING 等待背景排程對帳", orderNo, ex);
        }

        return orderRepository.findByOrderNo(orderNo).orElse(order);
    }

    /**
     * 2. 單筆訂單對帳補償（供 @Scheduled 背景排程呼叫，不加 @Transactional 避免查單 I/O 占用 DB 連線）
     */
    public void reconcileOrder(PaymentOrder order) {
        String orderNo = order.getOrderNo();

        // Step 1: 向銀行查詢該筆訂單的真實狀態（外部網路 I/O，在交易外執行）
        BankResponse queryResp = bankClient.queryOrder(orderNo);
        String bankStatus = queryResp != null ? queryResp.status() : "PENDING";

        // Step 2: 根據銀行查單結果進行原子狀態機推進（透過 TxService 開啟短交易）
        switch (bankStatus) {
            case "SUCCESS" -> {
                boolean updated = paymentOrderTxService.transitStatus(
                        orderNo, PaymentStatus.PENDING, PaymentStatus.SUCCESS, queryResp.bankTxId(), null);
                if (updated) {
                    log.info("對帳補償成功：訂單 [{}] 已確認扣款成功，銀行序號：{}", orderNo, queryResp.bankTxId());
                }
            }
            case "FAILED" -> {
                boolean updated = paymentOrderTxService.transitStatus(
                        orderNo, PaymentStatus.PENDING, PaymentStatus.FAILED, null, queryResp.message());
                if (updated) {
                    log.info("對帳補償完成：訂單 [{}] 銀行確認失敗，原因：{}", orderNo, queryResp.message());
                }
            }
            default -> {
                // 銀行仍回傳 PENDING 或未知狀態：判斷重試次數是否已達上限
                int nextRetryCount = order.getRetryCount() + 1;
                if (nextRetryCount >= MAX_RECONCILE_RETRIES) {
                    String reason = "超過最大對帳次數(" + MAX_RECONCILE_RETRIES + ")仍未明，最後銀行訊息：" +
                            (queryResp != null ? queryResp.message() : "無回應");
                    boolean updated = paymentOrderTxService.transitStatus(
                            orderNo, PaymentStatus.PENDING, PaymentStatus.MANUAL_REVIEW, null, reason);
                    if (updated) {
                        log.error("對帳達上限轉人工：訂單 [{}] 已轉為 MANUAL_REVIEW", orderNo);
                    }
                } else {
                    // 指數退避：第 1 次重試失敗延後 2 秒、第 2 次延後 4 秒...
                    long backoffSeconds = (long) Math.pow(2, nextRetryCount);
                    Instant nextReconcileAt = Instant.now().plusSeconds(backoffSeconds);
                    paymentOrderTxService.scheduleNextReconcile(orderNo, nextReconcileAt);
                    log.info("訂單 [{}] 銀行仍在處理中，累計重試 {} 次，預計 {} 秒後再次對帳",
                            orderNo, nextRetryCount, backoffSeconds);
                }
            }
        }
    }


}