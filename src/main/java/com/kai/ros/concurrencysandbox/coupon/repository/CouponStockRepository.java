package com.kai.ros.concurrencysandbox.coupon.repository;

import com.kai.ros.concurrencysandbox.coupon.entity.CouponStock;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CouponStockRepository extends JpaRepository<CouponStock, Long> {
}