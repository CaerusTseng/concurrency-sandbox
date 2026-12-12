package com.kai.ros.concurrencysandbox.payment.repository;

import com.kai.ros.concurrencysandbox.payment.entity.PaymentOrder;
import com.kai.ros.concurrencysandbox.payment.entity.PaymentStatus;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

public interface PaymentOrderRepository extends JpaRepository<PaymentOrder, Long> {

    Optional<PaymentOrder> findByOrderNo(String orderNo);

    /**
     * 撈取已到對帳時間的 PENDING 訂單（限制單次批次筆數，避免一次撈爆記憶體）
     */
    List<PaymentOrder> findTop50ByStatusAndNextReconcileAtBeforeOrderByNextReconcileAtAsc(
            PaymentStatus status, Instant now);

    /**
     * 原子條件更新：唯有當前狀態為 expectedOldStatus 時才允許流轉至 newStatus
     */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE PaymentOrder p SET p.status = :newStatus, p.bankTxId = :bankTxId, " +
            "p.failReason = :failReason, p.updatedAt = :now " +
            "WHERE p.orderNo = :orderNo AND p.status = :expectedOldStatus")
    int compareAndSetStatus(@Param("orderNo") String orderNo,
                            @Param("expectedOldStatus") PaymentStatus expectedOldStatus,
                            @Param("newStatus") PaymentStatus newStatus,
                            @Param("bankTxId") String bankTxId,
                            @Param("failReason") String failReason,
                            @Param("now") Instant now);

    /**
     * 對帳仍為 PENDING 時，推進重試次數與下次指數退避（Exponential Backoff）時間
     */
    @Modifying(clearAutomatically = true)
    @Query("UPDATE PaymentOrder p SET p.retryCount = p.retryCount + 1, " +
            "p.nextReconcileAt = :nextReconcileAt, p.updatedAt = :now " +
            "WHERE p.orderNo = :orderNo AND p.status = 'PENDING'")
    int scheduleNextReconcile(@Param("orderNo") String orderNo,
                              @Param("nextReconcileAt") Instant nextReconcileAt,
                              @Param("now") Instant now);


}
