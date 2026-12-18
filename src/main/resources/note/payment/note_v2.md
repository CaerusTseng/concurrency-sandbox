Payment 超時與 `@Scheduled` 自動對帳補償機制技術筆記
本文件整理 `concurrency-sandbox` 專案中實作的 Payment 扣款逾時處理與背景自動對帳補償機制，涵蓋狀態機設計、關鍵 SQL 與併發保護、指數退避策略，以及 Awaitility 整合測試驗證結果。
---
1. 狀態機流程
```text
建立訂單 / 呼叫銀行扣款
   │
   ├─ 同步成功 ──────────────────────────► SUCCESS（終態）
   ├─ 同步明確失敗 ──────────────────────► FAILED（終態）
   └─ Timeout / 未知異常 ─► PENDING（落庫，設定 next_reconcile_at = now + 2s）
                              │
                              ▼ （由 @Scheduled 每秒掃描到期訂單）
                       呼叫銀行查詢 API
                              │
         ┌────────────────────┼────────────────────┐
         ▼                    ▼                    ▼
     實際已扣款           明確未扣款            仍在處理中
         │                    │                    │
         ▼                    ▼             retry_count < 3 ?
      SUCCESS              FAILED           ├─ 是：retry_count + 1
      （終態）             （終態）         │       設定退避後 next_reconcile_at
                                            └─ 否：達上限
                                                    │
                                                    ▼
                                              MANUAL_REVIEW（終態，轉人工）
```
---
2. 關鍵 SQL 與併發保護
   所有寫入都圍繞 狀態條件更新（CAS） 與 複合索引，避免多執行緒或排程重疊時重複覆蓋終態訂單：
   複合索引（加速排程掃描）
```sql
CREATE INDEX IDX_STATUS_NEXT_RETRY
    ON payment_order (status, next_reconcile_at);
```
撈取逾時未決訂單（限制批次大小）
```sql
SELECT *
FROM payment_order
WHERE status = 'PENDING'
  AND next_reconcile_at < :now
ORDER BY next_reconcile_at
FETCH FIRST 50 ROWS ONLY;
```
終態補償更新（帶 `status = 'PENDING'` 保護）
```sql
UPDATE payment_order
SET status      = :targetStatus,   -- SUCCESS / FAILED / MANUAL_REVIEW
    bank_tx_id  = :bankTxId,
    fail_reason = :failReason,
    updated_at  = :now
WHERE order_no = :orderNo
  AND status   = 'PENDING';
```
未決重試（DB 端原子遞增 `retry_count`）
```sql
UPDATE payment_order
SET retry_count       = retry_count + 1,
    next_reconcile_at = :nextReconcileAt,
    updated_at        = :now
WHERE order_no = :orderNo
  AND status   = 'PENDING';
```
---
3. 指數退避（Exponential Backoff）與時間軸
   排程固定每秒掃一次，但透過 `next_reconcile_at` 控制每筆訂單真正可以被重試的時機：
   階段	觸發條件	`retry_count`	下一次延遲	結果
   同步逾時	扣款 API 丟出 `SocketTimeoutException`	`0`	`+2 秒`	維持 `PENDING`
   第 1 次對帳	`now > next_reconcile_at`	`0 → 1`	`+2 秒`	銀行處理中，維持 `PENDING`
   第 2 次對帳	`now > next_reconcile_at`	`1 → 2`	`+4 秒`	銀行處理中，維持 `PENDING`
   第 3 次對帳	`now > next_reconcile_at`	`2`（達上限 `3`）	—	轉 `MANUAL_REVIEW`，記錄 `fail_reason`
   設計重點：將「排程掃描頻率（1 秒）」與「單筆重試間隔（2s → 2s → 4s）」解耦，既能即時撈到剛到期的訂單，又能避免在銀行端卡頓時瘋狂打爆對帳 API。
---
4. 交易邊界與整合測試重點
   避免 `@Transactional` Self-Invocation 與長交易
   將獨立的 DB 狀態更新抽離至 `PaymentOrderTxService`。
   `PaymentService` 在呼叫外部銀行 API（IO 操作）時不持有 DB 連線與交易，避免因銀行逾時拖垮連線池。
   非同步整合測試（Awaitility）
   使用 `await().atMost(...).pollInterval(Duration.ofMillis(500)).untilAsserted(...)` 搭配每次重新查詢 `orderRepository.findByOrderNo(...)` 撈取 DB 最新快照，取代死等且容易 flaky 的 `Thread.sleep()`：
   劇本一（`TIMEOUT_BUT_BANK_SUCCESS`）：
   同步階段先落庫為 `PENDING`、`bankTxId == null`。
   排程於約 3.1 秒 內偵測到期並完成補償，狀態轉為 `SUCCESS` 且回填 `BANK_` 開頭序號。
   劇本二（`TIMEOUT_AND_BANK_PROCESSING`）：
   模擬銀行持續處理中，依序觸發 3 次對帳（間隔 `2s → 2s → 4s`）。
   約 9.25 秒 內達最大對帳次數，狀態轉為 `MANUAL_REVIEW` 並寫入 `failReason`（包含 `"超過最大對帳次數"`）。