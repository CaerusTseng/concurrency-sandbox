package com.kai.ros.concurrencysandbox.coupon.exception;

/**
 * 專用於高併發已知業務拒絕場景（如售罄、重複領取）的輕量級例外。
 * 覆寫 fillInStackTrace() 避免 JVM 每次拋出時抓取完整方法呼叫堆疊，大幅降低 CPU 與 GC 開銷。
 */
public class BusinessFastException extends RuntimeException {

    public BusinessFastException(String message) {
        super(message, null, false, false);
    }

    @Override
    public synchronized Throwable fillInStackTrace() {
        return this;
    }
}