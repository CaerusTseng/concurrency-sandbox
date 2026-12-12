package com.kai.ros.concurrencysandbox.payment.client;

import lombok.Setter;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.net.SocketTimeoutException;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class MockBankGatewayClient {

    // 1. 定義銀行回傳資料結構
    public record BankResponse(
            String status,
            String bankTxId,
            String message
    ) {
    }

    // 2. 定義模擬模式列舉（涵蓋金流對接最常見的四種劇本）
    public enum SimulationMode {
        NORMAL_SUCCESS,              // 正常扣款成功並立即回傳
        NORMAL_FAIL,                 // 正常拒絕（如餘額不足、帳號異常）
        TIMEOUT_BUT_BANK_SUCCESS,    // 銀行端其實已扣款成功，但網路回傳超時（最關鍵測試情境）
        TIMEOUT_AND_BANK_PROCESSING  // 網路超時，且銀行內部也還在處理中（用來測試多次重試與轉人工）
    }

    // 3. 銀行端內部帳本：Key 是訂單編號 (orderNo)，Value 是銀行端的實際交易結果
    private final Map<String, BankResponse> bankLedger = new ConcurrentHashMap<>();

    // 4. 方便測試用的重置方法（每次跑新測試前可清空銀行帳本）
    public void clearLedger() {
        bankLedger.clear();
    }

    // 5. 儲存目前模式（用 volatile 確保多執行緒壓測或排程執行緒能立刻讀到最新設定）
    // 6. 提供給 JUnit 測試切換劇本的 setter（順便把 clearLedger 放一起方便重置）
    @Setter
    private volatile SimulationMode mode = SimulationMode.NORMAL_SUCCESS;

    public BankResponse charge(String orderNo, String userId, BigDecimal amount) {

        if (userId == null || userId.isBlank() || amount == null || amount.compareTo(BigDecimal.ZERO) <= 0) {
            BankResponse invalidResp = new BankResponse("FAILED", null, "無效的扣款帳號或金額");
            bankLedger.put(orderNo, invalidResp);
            return invalidResp;
        }

        return switch (mode) {
            case NORMAL_SUCCESS -> {
                String txId = "BANK_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
                BankResponse resp = new BankResponse("SUCCESS", txId, "扣款成功");
                bankLedger.put(orderNo, resp);
                yield resp;
            }
            case NORMAL_FAIL -> {
                BankResponse resp = new BankResponse("FAILED", null, "餘額不足或帳戶異常");
                bankLedger.put(orderNo, resp);
                yield resp;
            }
            case TIMEOUT_BUT_BANK_SUCCESS -> {
                // 關鍵模擬：銀行端其實已經扣款成功並記帳，但回傳封包時網路超時
                String txId = "BANK_" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
                bankLedger.put(orderNo, new BankResponse("SUCCESS", txId, "扣款成功"));
                throw new RuntimeException(new SocketTimeoutException("銀行處理逾時"));
            }
            case TIMEOUT_AND_BANK_PROCESSING -> {
                // 模擬銀行端自己也還在處理中，同時連線超時
                bankLedger.put(orderNo, new BankResponse("PENDING", null, "銀行處理中"));
                throw new RuntimeException(new SocketTimeoutException("銀行處理逾時"));
            }
        };
    }

    public  BankResponse queryOrder(String orderNo) {
        return bankLedger.getOrDefault(
                orderNo, new BankResponse("PENDING", null, "銀行查無此筆或仍在處理中"));
    }

}
