package com.kai.ros.concurrencysandbox.payment.scheduler;

import com.kai.ros.concurrencysandbox.payment.entity.PaymentOrder;
import com.kai.ros.concurrencysandbox.payment.entity.PaymentStatus;
import com.kai.ros.concurrencysandbox.payment.repository.PaymentOrderRepository;
import com.kai.ros.concurrencysandbox.payment.service.PaymentService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.List;

@Slf4j
@Component
@RequiredArgsConstructor
public class PaymentReconcileScheduler {

    private final PaymentOrderRepository paymentOrderRepository;
    private final PaymentService paymentService;

    @Scheduled(fixedDelay = 1000)
    public void reconcilePendingOrders() {
        List<PaymentOrder> result =
                paymentOrderRepository.findTop50ByStatusAndNextReconcileAtBeforeOrderByNextReconcileAtAsc(
                        PaymentStatus.PENDING, Instant.now());

        if (result.isEmpty()) {
            return;
        }

        log.info("偵測到 {} 筆逾時未決的 PENDING 訂單，開始執行背景對帳...", result.size());
        for (PaymentOrder paymentOrder : result) {
            try {
                paymentService.reconcileOrder(paymentOrder);
            } catch (Exception e) {
                log.error("背景對帳排程處理訂單 [{}] 時發生異常", paymentOrder.getOrderNo(), e);
            }
        }
    }
}