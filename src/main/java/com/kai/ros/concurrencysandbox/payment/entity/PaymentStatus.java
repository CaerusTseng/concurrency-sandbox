package com.kai.ros.concurrencysandbox.payment.entity;

public enum PaymentStatus {

    INIT,           // 訂單初始建立
    PENDING,        // 銀行處理中 或 連線超時, 狀態未明
    SUCCESS,        // 終態：銀行確認交易成功
    FAILED,         // 終態：銀行確認交易失敗
    MANUAL_REVIEW,  // 超過最大重試次數仍未明，轉人工對帳
}
