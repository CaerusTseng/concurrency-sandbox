package com.kai.ros.concurrencysandbox.coupon.repository;

import com.kai.ros.concurrencysandbox.coupon.entity.CouponStock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface CouponStockRepository extends JpaRepository<CouponStock, Long> {

    @Modifying(clearAutomatically = true)
    @Query("UPDATE CouponStock c SET c.remainingStock = c.remainingStock - 1 " +
            "WHERE c.id = :id AND c.remainingStock > 0")
    int decreaseStock(@Param("id") Long id);
}