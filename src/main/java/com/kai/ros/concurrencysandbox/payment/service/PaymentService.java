package com.kai.ros.concurrencysandbox.payment.service;

import com.kai.ros.concurrencysandbox.payment.client.MockBankGatewayClient;
import com.kai.ros.concurrencysandbox.payment.client.MockBankGatewayClient.BankResponse;
import com.kai.ros.concurrencysandbox.payment.entity.PaymentOrder;
import com.kai.ros.concurrencysandbox.payment.entity.PaymentStatus;
import com.kai.ros.concurrencysandbox.payment.repository.PaymentOrderRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
                default -> log.info("訂單 [{}] 銀行回覆狀態為 {}，維持 PENDING 等待排程對帳", orderNo, response.status());
            }

        } catch (Exception ex) {
            // TODO 2: 發生網路超時（SocketTimeoutException）或未知連線異常！
            // 絕對不能直接把訂單改成 FAILED！
            // 記錄 warn log，讓訂單保持 PENDING 狀態，交由後續背景排程對帳補償，直到有確定狀態才 update
        }

        return orderRepository.findByOrderNo(orderNo).orElse(order);
    }

    /**
     * 2. 單筆訂單對帳補償（供 @Scheduled 背景排程呼叫）
     */
    public void reconcileOrder(PaymentOrder order) {
        String orderNo = order.getOrderNo();

        // Step 1: 向銀行查詢該筆訂單的真實狀態
        BankResponse queryResp = bankClient.queryOrder(orderNo);

        // TODO 3: 根據銀行查單結果進行狀態機推進：
        // - 若銀行回傳 "SUCCESS"：呼叫 orderRepository.compareAndSetStatus(...) 將 PENDING 改為 SUCCESS，並填入 bankTxId
        // - 若銀行回傳 "FAILED"：呼叫 orderRepository.compareAndSetStatus(...) 將 PENDING 改為 FAILED，並填入 failReason
        // - 若銀行仍回傳 "PENDING"（還在處理中）：
        //     * 檢查 order.getRetryCount() + 1 是否已達 MAX_RECONCILE_RETRIES：
        //         - 已達上限：將狀態改為 PaymentStatus.MANUAL_REVIEW（failReason 寫入 "超過最大對帳次數仍未明"）
        //         - 未達上限：呼叫 orderRepository.scheduleNextReconcile(...) 推進重試次數與下次時間（例如指數退避：now + 2^(retry+1) 秒）
    }


}