package com.kai.ros.concurrencysandbox.payment.entity;

import com.kai.ros.concurrencysandbox.common.entity.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

import java.math.BigDecimal;
import java.time.Instant;

@Entity
@Table(name = "payment_order", indexes = {
        @Index(name = "IDX_STATUS_NEXT_RETRY", columnList = "status, next_reconcile_at")
})
@Getter
@Setter
@NoArgsConstructor
public class PaymentOrder extends BaseTimeEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "order_no", nullable = false, unique = true, length = 32)
    private String orderNo;

    @Column(name = "user_id", nullable = false, length = 50)
    private String userId;

    @Column(name = "amount", nullable = false, precision = 12, scale = 2)
    private BigDecimal amount;

    @Enumerated(EnumType.STRING)
    @Column(name = "status", nullable = false, length = 20)
    private PaymentStatus status;

    @Column(name = "bank_tx_id", length = 64)
    private String bankTxId;

    @Column(name = "fail_reason", length = 255)
    private String failReason;

    @Column(name = "retry_count", nullable = false)
    private int retryCount = 0;

    @Column(name = "next_reconcile_at")
    private Instant nextReconcileAt;

    public PaymentOrder(String orderNo, String userId, BigDecimal amount) {
        this.orderNo = orderNo;
        this.userId = userId;
        this.amount = amount;
        this.status = PaymentStatus.INIT;
    }
}