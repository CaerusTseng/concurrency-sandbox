package com.kai.ros.concurrencysandbox.coupon.entity;

import com.kai.ros.concurrencysandbox.common.entity.BaseTimeEntity;
import jakarta.persistence.*;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.Setter;

@Entity
@Table(
	name = "COUPON_CLAIM_RECORD",
	uniqueConstraints = {
		@UniqueConstraint(name = "UK_COUPON_USER", columnNames = {"COUPON_ID", "USER_ID"})
	}
)
@Getter
@Setter
@NoArgsConstructor
public class CouponClaimRecord extends BaseTimeEntity {

	@Id
	@GeneratedValue(strategy = GenerationType.IDENTITY)
	private Long id;

	@Column(name = "COUPON_ID", nullable = false)
	private Long couponId;

	@Column(name = "USER_ID", nullable = false, length = 50)
	private String userId;

	public CouponClaimRecord(Long couponId, String userId) {
		this.couponId = couponId;
		this.userId = userId;
	}
}