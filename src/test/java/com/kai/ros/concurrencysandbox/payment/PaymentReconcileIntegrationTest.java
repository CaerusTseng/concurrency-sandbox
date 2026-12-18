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
import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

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
        // 在 Lambda 裡重新從 orderRepository.findByOrderNo(initialOrder.getOrderNo()) 撈出最新資料，
        // 驗證 status 已經變成 PaymentStatus.SUCCESS，且 bankTxId 不為 null 且以 "BANK_" 開頭！

        // Awaitility 專門用來測非同步（Asynchronous）行為的函式庫，在測 @Scheduled 排程、MQ 消費、或 @Async 時非常實用。
        // 核心概念：「每隔一小段時間去偷看一下結果，只要一符合條件就立刻通過往下跑；超過上限時間還不符合，才判失敗。」
        // 傳統測排程很容易寫成 Thread.sleep(6000) 再去 assertThat(...)，但這樣有兩個痛點：
        // 1. 浪費時間：排程如果 1.5 秒就補償完了，測試還是傻傻等滿 6 秒。
        // 2. 容易 flaky：如果本機剛好 CPU 喘一下，6.1 秒才跑完，測試就直接紅燈。

        await()
                .atMost(Duration.ofSeconds(6))              // 1. 最多等你 6 秒（超時就報錯）
                .pollInterval(Duration.ofMillis(500))       // 2. 每 0.5 秒重新檢查一次
                .conditionEvaluationListener(condition ->
                        System.out.printf("⏱️ 經過 %d ms | 剩餘 %d ms | 條件滿足: %s%n",
                                condition.getElapsedTimeInMS(),
                                condition.getRemainingTimeInMS(),
                                condition.isSatisfied())
                )
                .untilAsserted(() -> {                      // 3. 裡面放 AssertJ 的斷言
                    PaymentOrder updatedOrder = orderRepository.findByOrderNo(initialOrder.getOrderNo())
                            .orElseThrow();
                    System.out.printf("🔍 輪詢結果 -> orderNo=%s, status=%s, bankTxId=%s%n",
                            updatedOrder.getOrderNo(),
                            updatedOrder.getStatus(),
                            updatedOrder.getBankTxId());
                    assertThat(updatedOrder.getStatus()).isEqualTo(PaymentStatus.SUCCESS);
                    assertThat(updatedOrder.getBankTxId())
                            .isNotNull()
                            .startsWith("BANK_");
                });
        // await()：開啟一個等待條件的建構器（Builder）。

        // .atMost(Duration.ofSeconds(6))：設定最大容忍時間。
        //      如果在 6 秒內條件一直沒過，Awaitility 會拋出 ConditionTimeoutException，
        //      並把最後一次失敗的 AssertionError 印出來，讓你一眼看出卡在哪（例如「預期是 SUCCESS 但實際上是 PENDING」）。

        // .pollInterval(Duration.ofMillis(500))：設定輪詢間隔，每 500ms 重新執行一次裡面的 Lambda。
        //      如果沒有設，預設通常是 100ms，對打 DB 的整合測試來說稍微太頻繁，設 500ms 對 H2 或一般 DB 負擔比較溫和。

        // .untilAsserted(() -> { ... })：這是它最方便的地方。
        //      只要 Lambda 裡面的 assertThat(...) 丟出例外（代表還沒成功），Awaitility 不會立刻判測試失敗，
        //      而是會吞掉這個例外、等 500ms 後再重試一次；
        //      直到某一次全部 assertThat 都沒丟例外，這個方法就會立刻 return，測試直接亮綠燈。
    }

    @Test
    @DisplayName("劇本二：銀行持續處理中且超時 -> 達到最大對帳次數後應轉為 MANUAL_REVIEW")
    void shouldTransitToManualReviewAfterMaxRetries() {
        // 1. Arrange
        bankClient.setMode(SimulationMode.TIMEOUT_AND_BANK_PROCESSING);
        // 2. Act
        PaymentOrder initialOrder = paymentService.createAndPay("USER_002", new BigDecimal("1200.00"));
        // 3. Assert (同步階段先確認初始狀態)
        assertThat(initialOrder.getStatus()).isEqualTo(PaymentStatus.PENDING);
        // 4. Assert (等待排程跑完 3 次對帳)
        await()
                .atMost(Duration.ofSeconds(12))
                .pollInterval(Duration.ofMillis(500))
                .conditionEvaluationListener(condition ->
                        System.out.printf("⏱️ 經過 %d ms | 剩餘 %d ms | 條件滿足: %s%n",
                                condition.getElapsedTimeInMS(),
                                condition.getRemainingTimeInMS(),
                                condition.isSatisfied())
                )
                .untilAsserted(() -> {
                    PaymentOrder updatedOrder = orderRepository.findByOrderNo(initialOrder.getOrderNo())
                            .orElseThrow();
                    System.out.printf("🔍 輪詢結果 -> orderNo=%s, status=%s, bankTxId=%s%n",
                            updatedOrder.getOrderNo(),
                            updatedOrder.getStatus(),
                            updatedOrder.getBankTxId());
                    assertThat(updatedOrder.getStatus()).isEqualTo(PaymentStatus.MANUAL_REVIEW);
                    assertThat(updatedOrder.getFailReason()).contains("超過最大對帳次數");
                });
    }
}