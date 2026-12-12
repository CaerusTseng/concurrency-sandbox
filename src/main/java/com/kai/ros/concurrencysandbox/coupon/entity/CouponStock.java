package com.kai.ros.concurrencysandbox.coupon.entity;

import com.kai.ros.concurrencysandbox.common.entity.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(name = "COUPON_STOCK")
@Getter
@Setter
@NoArgsConstructor
public class CouponStock extends BaseTimeEntity {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "TITLE", nullable = false, length = 100)
	private String title;

	@Column(name = "TOTAL_STOCK", nullable = false)
	private Integer totalStock;

	@Column(name = "REMAINING_STOCK", nullable = false)
	private Integer remainingStock;

	@Column(name = "COUPON_NAME", nullable = false)
	private String couponName;

	@Version
	@Column(name = "VERSION", nullable = false)
	private Integer version;

	public CouponStock(String title, Integer totalStock) {
		this.title = title;
		this.totalStock = totalStock;
		this.remainingStock = totalStock;
	}
}