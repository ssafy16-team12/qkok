package com.team12.platform.giveaway.api;

import java.security.Principal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

import org.springframework.context.annotation.Profile;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.team12.platform.giveaway.service.CouponService;
import com.team12.platform.giveaway.service.CouponService.CouponUpload;
import com.team12.platform.giveaway.service.GiveawayErrors;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 호스트의 쿠폰 등록, 재고 확인, 배정 전 삭제(GIFT-01·02·03).
 */
@Profile("api")
@RestController
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class CouponController {
	private final CouponService couponService;

	/**
	 * {@code files}와 {@code codes}는 같은 순서로 짝을 이룬다. n번째 이미지의 쿠폰 코드가 n번째 코드다.
	 */
	@PostMapping(path = "/api/giveaways/{id}/coupons", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	@ResponseStatus(HttpStatus.CREATED)
	public RegisterCouponsResponse register(Principal principal,
		@PathVariable("id")
		long giveawayId,
		@RequestPart("files")
		List<MultipartFile> files,
		@RequestParam("codes")
		List<String> codes,
		@RequestParam(name = "expiresAt", required = false)
		@DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME)
		Instant expiresAt) {
		long userId = GiveawayApiPrincipal.userId(principal);
		if (files.size() != codes.size()) {
			throw GiveawayErrors.validation("codes");
		}
		var uploads = new ArrayList<CouponUpload>(files.size());
		for (int i = 0; i < files.size(); i++) {
			var file = files.get(i);
			uploads.add(new CouponUpload(Objects.requireNonNullElse(file.getOriginalFilename(), ""), file,
				file.getSize(), codes.get(i)));
		}
		return RegisterCouponsResponse.from(couponService.register(userId, giveawayId, uploads, expiresAt));
	}

	@GetMapping("/api/giveaways/{id}/coupons")
	public CouponStockResponse findStock(Principal principal,
		@PathVariable("id")
		long giveawayId) {
		return CouponStockResponse.from(couponService.findStock(GiveawayApiPrincipal.userId(principal), giveawayId));
	}

	@DeleteMapping("/api/coupons/{id}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	public void delete(Principal principal,
		@PathVariable("id")
		long couponId) {
		couponService.delete(GiveawayApiPrincipal.userId(principal), couponId);
	}
}
