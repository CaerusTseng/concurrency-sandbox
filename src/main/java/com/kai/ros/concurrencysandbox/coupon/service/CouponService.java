package com.kai.ros.concurrencysandbox.coupon.service;

import com.kai.ros.concurrencysandbox.coupon.entity.CouponClaimRecord;
import com.kai.ros.concurrencysandbox.coupon.entity.CouponStock;
import com.kai.ros.concurrencysandbox.coupon.repository.CouponClaimRecordRepository;
import com.kai.ros.concurrencysandbox.coupon.repository.CouponStockRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class CouponService {

	private final CouponStockRepository couponStockRepository;
	private final CouponClaimRecordRepository claimRecordRepository;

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
}