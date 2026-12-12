package com.kai.ros.concurrencysandbox.coupon.service;

import com.kai.ros.concurrencysandbox.coupon.entity.CouponClaimRecord;
import com.kai.ros.concurrencysandbox.coupon.entity.CouponStock;
import com.kai.ros.concurrencysandbox.coupon.exception.BusinessFastException;
import com.kai.ros.concurrencysandbox.coupon.repository.CouponClaimRecordRepository;
import com.kai.ros.concurrencysandbox.coupon.repository.CouponStockRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

@Service
@RequiredArgsConstructor
public class CouponService {

	private static final BusinessFastException SOLD_OUT_FAST_EXCEPTION =
			new BusinessFastException("優惠券已搶光（JVM 本地熔斷 - 無堆疊開銷）");

	private static final BusinessFastException DUPLICATE_CLAIM_EXCEPTION =
			new BusinessFastException("您已經領取過此優惠券");

	private final CouponStockRepository couponStockRepository;
	private final CouponClaimRecordRepository claimRecordRepository;
	private final TransactionTemplate transactionTemplate;

	/**
	 * 供測試前重置狀態或後台補貨時清除售罄標記
	 */
	public void clearSoldOutFlag(Long couponId) {
		soldOutCoupons.remove(couponId);
	}

	// JVM 本地記憶體售罄標記（執行緒安全）
	private final Set<Long> soldOutCoupons = ConcurrentHashMap.newKeySet();

	/**
	 * 【對照組 1】無鎖保護的標準寫法（高併發下會發生超賣）
	 */
	@Transactional
	public void claimUnsafe(Long couponId, String userId) {
		// 1. 檢查是否已領過
		if (claimRecordRepository.existsByCouponIdAndUserId(couponId, userId)) {
			throw new IllegalStateException("您已經領取過此優惠券");
		}

		// 2. 查詢庫存
		CouponStock stock = couponStockRepository.findById(couponId)
			.orElseThrow(() -> new IllegalArgumentException("優惠券活動不存在"));

		// 3. 檢查剩餘數量
		if (stock.getRemainingStock() <= 0) {
			throw new IllegalStateException("優惠券已搶光");
		}

		// 4. 扣減庫存並寫入領取紀錄
		stock.setRemainingStock(stock.getRemainingStock() - 1);
		couponStockRepository.save(stock);
		claimRecordRepository.save(new CouponClaimRecord(couponId, userId));
	}



	/**
	 * 【對照組 2】資料庫原子條件更新（不超賣、無鎖等待、零誤殺）
	 */
	@Transactional
	public void claimWithAtomicUpdate(Long couponId, String userId) {
		// 1. 檢查是否已領過
		if (claimRecordRepository.existsByCouponIdAndUserId(couponId, userId)) {
			throw new IllegalStateException("您已經領取過此優惠券");
		}

		// 2. 直接在資料庫層執行原子條件扣減，由 affectedRows 決定是否搶到
		int updatedRows = couponStockRepository.decreaseStock(couponId);
		if (updatedRows == 0) {
			throw new IllegalStateException("優惠券已搶光");
		}

		// 3. 扣減成功才寫入領取明細
		claimRecordRepository.save(new CouponClaimRecord(couponId, userId));
	}



	/**
	 * 【對照組 3】JVM 本地記憶體快速熔斷 + 資料庫原子條件更新
	 * 注意：此方法刻意不加 @Transactional，確保售罄後連資料庫連線都不會去借
	 */
	public void claimWithAtomicUpdateAndLocalCache(Long couponId, String userId) {
		// 1. 第一道防線：先看 JVM 記憶體標記，已售罄直接秒回，零 DB 連線、零 SQL 查詢
		if (soldOutCoupons.contains(couponId)) {
			throw new IllegalStateException("優惠券已搶光（JVM 本地熔斷）");
		}

		// 2. 尚未售罄才開啟資料庫交易執行扣減
		transactionTemplate.executeWithoutResult(status -> {
			// 二次檢查，減少剛好在歸零瞬間湧入的併發查詢
			if (soldOutCoupons.contains(couponId)) {
				throw new IllegalStateException("優惠券已搶光（JVM 本地熔斷）");
			}

			if (claimRecordRepository.existsByCouponIdAndUserId(couponId, userId)) {
				throw new IllegalStateException("您已經領取過此優惠券");
			}

			int updatedRows = couponStockRepository.decreaseStock(couponId);
			if (updatedRows == 0) {
				// 3. 偵測到庫存歸零，立即標記該活動為已售罄
				soldOutCoupons.add(couponId);
				throw new IllegalStateException("優惠券已搶光");
			}

			claimRecordRepository.save(new CouponClaimRecord(couponId, userId));
		});
	}



	/**
	 * 【對照組 4】JVM 本地記憶體快速熔斷 + 無 StackTrace 輕量例外（極限吞吐測試）
	 */
	public void claimWithFastException(Long couponId, String userId) {
		if (soldOutCoupons.contains(couponId)) {
			throw SOLD_OUT_FAST_EXCEPTION;
		}

		transactionTemplate.executeWithoutResult(status -> {
			if (soldOutCoupons.contains(couponId)) {
				throw SOLD_OUT_FAST_EXCEPTION;
			}

			if (claimRecordRepository.existsByCouponIdAndUserId(couponId, userId)) {
				throw DUPLICATE_CLAIM_EXCEPTION;
			}

			int updatedRows = couponStockRepository.decreaseStock(couponId);
			if (updatedRows == 0) {
				soldOutCoupons.add(couponId);
				throw SOLD_OUT_FAST_EXCEPTION;
			}

			claimRecordRepository.save(new CouponClaimRecord(couponId, userId));
		});
	}
}