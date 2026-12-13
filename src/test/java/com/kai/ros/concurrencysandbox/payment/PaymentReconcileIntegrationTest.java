package com.kai.ros.concurrencysandbox.payment;

import com.kai.ros.concurrencysandbox.payment.client.MockBankGatewayClient;
import com.kai.ros.concurrencysandbox.payment.client.MockBankGatewayClient.SimulationMode;
import com.kai.ros.concurrencysandbox.payment.entity.PaymentOrder;
import com.kai.ros.concurrencysandbox.payment.entity.PaymentStatus;
import com.kai.ros.concurrencysandbox.payment.repository.PaymentOrderRepository;
import com.kai.ros.concurrencysandbox.payment.service.PaymentService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest
class PaymentReconcileIntegrationTest {

    @Autowired
    private PaymentService paymentService;

    @Autowired
    private PaymentOrderRepository orderRepository;

    @Autowired
    private MockBankGatewayClient bankClient;

    @BeforeEach
    void setUp() {
        // 每次測試前清空資料表與銀行帳本，避免前後測試互相干擾
        orderRepository.deleteAll();
        bankClient.clearLedger();
        bankClient.setMode(SimulationMode.NORMAL_SUCCESS);
    }

    @Test
    @DisplayName("劇本一：銀行扣款 API 超時但實際已扣款成功 -> 應先落庫 PENDING，並由排程自動補償為 SUCCESS")
    void shouldReconcileToSuccessWhenBankTimedOutButCharged() {
        // 1. Arrange：設定銀行模擬「超時但其實已扣款」
        bankClient.setMode(SimulationMode.TIMEOUT_BUT_BANK_SUCCESS);

        // 2. Act：發起扣款
        PaymentOrder initialOrder = paymentService.createAndPay("USER_001", new BigDecimal("500.00"));

        // 3. Assert (同步階段)：剛超時回傳時，狀態必須停在 PENDING，且尚未拿到 bankTxId
        assertThat(initialOrder.getStatus()).isEqualTo(PaymentStatus.PENDING);
        assertThat(initialOrder.getBankTxId()).isNull();

        // 4. Assert (非同步排程補償階段)：
        // TODO 1: 使用 await().atMost(Duration.ofSeconds(6)).pollInterval(Duration.ofMillis(500)).untilAsserted(() -> { ... })
        // 在 Lambda 裡重新從 orderRepository.findByOrderNo(initialOrder.getOrderNo()) 撈出最新資料，
        // 驗證 status 已經變成 PaymentStatus.SUCCESS，且 bankTxId 不為 null 且以 "BANK_" 開頭！
    }

    @Test
    @DisplayName("劇本二：銀行持續處理中且超時 -> 達到最大對帳次數後應轉為 MANUAL_REVIEW")
    void shouldTransitToManualReviewAfterMaxRetries() {
        // TODO 2:
        // 1. 設定 bankClient.setMode(SimulationMode.TIMEOUT_AND_BANK_PROCESSING)
        // 2. 呼叫 paymentService.createAndPay("USER_002", new BigDecimal("1200.00"))
        // 3. 用 await().atMost(Duration.ofSeconds(12)) 等待排程跑完 3 次對帳
        // 4. 驗證最終資料庫裡的訂單 status 變成 PaymentStatus.MANUAL_REVIEW，且 failReason 包含 "超過最大對帳次數"
    }
}