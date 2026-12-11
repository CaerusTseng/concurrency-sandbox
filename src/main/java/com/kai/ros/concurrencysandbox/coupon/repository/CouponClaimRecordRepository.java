package com.kai.ros.concurrencysandbox.coupon.repository;

import com.kai.ros.concurrencysandbox.coupon.entity.CouponClaimRecord;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CouponClaimRecordRepository extends JpaRepository<CouponClaimRecord, Long> {
	boolean existsByCouponIdAndUserId(Long couponId, String userId);
}