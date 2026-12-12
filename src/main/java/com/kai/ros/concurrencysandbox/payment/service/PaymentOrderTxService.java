package com.kai.ros.concurrencysandbox.payment.service;

import com.kai.ros.concurrencysandbox.payment.entity.PaymentOrder;
import com.kai.ros.concurrencysandbox.payment.entity.PaymentStatus;
import com.kai.ros.concurrencysandbox.payment.repository.PaymentOrderRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

@Service
@RequiredArgsConstructor
public class PaymentOrderTxService {

    private final PaymentOrderRepository orderRepository;

    /**
     * 短交易：建立訂單並直接以 PENDING 狀態落庫，預設 2 秒後允許首次對帳
     * 先把訂單寫進資料庫並立刻 commit（確保萬一接下來網路斷線或程式崩潰，這筆交易在資料庫裡已經有案可查，不會憑空消失）
     */
    @Transactional
    protected PaymentOrder initPendingOrder(String orderNo, String userId, BigDecimal amount) {
        PaymentOrder order = new PaymentOrder(orderNo, userId, amount);
        order.setStatus(PaymentStatus.PENDING);
        order.setNextReconcileAt(Instant.now().plus(2, ChronoUnit.SECONDS));
        return orderRepository.save(order);
    }

    /**
     * 短交易封裝：原子推進狀態（若在同一類別內部呼叫 @Transactional 方法要注意 Spring AOP 代理限制，
     * 這裡直接呼叫 Repository 的 @Modifying 方法自帶交易，或可透過 self-injection / 獨立交易邊界執行）
     */
    @Transactional
    public boolean transitStatus(String orderNo, PaymentStatus oldStatus, PaymentStatus newStatus,
                                 String bankTxId, String failReason) {
        int updated = orderRepository.compareAndSetStatus(
                orderNo, oldStatus, newStatus, bankTxId, failReason, Instant.now());
        return updated == 1;
    }

    /**
     * （當銀行仍回 PENDING 且未達重試上限時，推進 retryCount 與下次對帳時間）
     */
    @Transactional
    public void scheduleNextReconcile(String orderNo, Instant nextReconcileAt) {
        orderRepository.scheduleNextReconcile(orderNo, nextReconcileAt, Instant.now());
    }
}
