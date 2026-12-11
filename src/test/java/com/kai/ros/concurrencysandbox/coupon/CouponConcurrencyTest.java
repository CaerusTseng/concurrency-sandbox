package com.kai.ros.concurrencysandbox.coupon;

import com.kai.ros.concurrencysandbox.coupon.entity.CouponStock;
import com.kai.ros.concurrencysandbox.coupon.repository.CouponClaimRecordRepository;
import com.kai.ros.concurrencysandbox.coupon.repository.CouponStockRepository;
import com.kai.ros.concurrencysandbox.coupon.service.CouponService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

@SpringBootTest
class CouponConcurrencyTest {

	@Autowired
	private CouponService couponService;

	@Autowired
	private CouponStockRepository couponStockRepository;

	@Autowired
	private CouponClaimRecordRepository claimRecordRepository;

	private Long testCouponId;

	@BeforeEach
	void setUp() {
		claimRecordRepository.deleteAll();
		couponStockRepository.deleteAll();

		// 建立一個總量只有 10 張的優惠券活動
		CouponStock coupon = couponStockRepository.save(new CouponStock("限量10張測試券", 10));
		testCouponId = coupon.getId();
	}

	@Test
	@DisplayName("N 人同時搶10張券 - 觀察無鎖保護下的併發行為")
	void testConcurrentClaim_Unsafe() throws InterruptedException {
		int threadCount = 500;
		ExecutorService executor = Executors.newFixedThreadPool(threadCount);
		CountDownLatch readyLatch = new CountDownLatch(threadCount); // 確保 N 個執行緒都準備好
		CountDownLatch startLatch = new CountDownLatch(1);           // 開始：同時開跑
		CountDownLatch doneLatch = new CountDownLatch(threadCount);  // 等待 N 個執行緒全部結束

		AtomicInteger successCount = new AtomicInteger(0);
		AtomicInteger failCount = new AtomicInteger(0);

		for (int i = 1; i <= threadCount; i++) {
			final String userId = "USER_" + i;
			executor.submit(() -> {
				try {
					readyLatch.countDown();
					startLatch.await(); // 所有執行緒卡在這裡等發令槍

					couponService.claimUnsafe(testCouponId, userId);
					successCount.incrementAndGet();
				} catch (Exception e) {
					failCount.incrementAndGet();
				} finally {
					doneLatch.countDown();
				}
			});
		}

		readyLatch.await();      // 等 N 個人全部站上起跑線
		startLatch.countDown();  // N 個人同一毫秒衝進 claimUnsafe
		doneLatch.await();       // 等所有人跑完
		executor.shutdown();

		CouponStock finalStock = couponStockRepository.findById(testCouponId).orElseThrow();
		long actualRecordCount = claimRecordRepository.count();

		System.out.println("=========================================");
		System.out.println("初始總庫存：10");
		System.out.println("成功搶到人數 (successCount)：" + successCount.get());
		System.out.println("失敗人數 (failCount)：" + failCount.get());
		System.out.println("資料庫最終剩餘庫存：" + finalStock.getRemainingStock());
		System.out.println("資料庫領取明細總筆數：" + actualRecordCount);
		System.out.println("=========================================");
	}
}