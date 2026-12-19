package com.team12.platform.giveaway.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import com.team12.platform.common.exception.ApiExceptionHandler;
import com.team12.platform.giveaway.service.CouponService;
import com.team12.platform.giveaway.service.CouponService.CouponItem;
import com.team12.platform.giveaway.service.CouponService.CouponStock;
import com.team12.platform.giveaway.service.CouponService.CouponUpload;
import com.team12.platform.giveaway.service.CouponService.RegisteredCoupons;
import com.team12.platform.giveaway.service.GiveawayErrors;

class CouponControllerTest {
	private static final String COUPONS = "/api/giveaways/5/coupons";

	private final CouponService service = mock(CouponService.class);
	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.standaloneSetup(new CouponController(service))
			.setControllerAdvice(new ApiExceptionHandler())
			.build();
	}

	@Test
	@SuppressWarnings("unchecked")
	void registersImagesPairedWithCodesInOrder() throws Exception {
		when(service.register(eq(42L), eq(5L), anyList(), any()))
			.thenReturn(new RegisteredCoupons(List.of(11L), List.of("b.png")));

		mvc.perform(multipart(COUPONS)
			.file(image("a.png"))
			.file(image("b.png"))
			.param("codes", "CODE-A", "CODE-B")
			.param("expiresAt", "2027-01-31T14:59:59Z")
			.principal(() -> "42"))
			.andExpect(status().isCreated())
			.andExpect(content().json("""
				{"created":[{"couponId":11}],"duplicates":[{"fileName":"b.png"}]}
				""", JsonCompareMode.STRICT));

		ArgumentCaptor<List<CouponUpload>> uploads = ArgumentCaptor.forClass(List.class);
		verify(service).register(eq(42L), eq(5L), uploads.capture(), eq(Instant.parse("2027-01-31T14:59:59Z")));
		assertThat(uploads.getValue()).extracting(CouponUpload::fileName, CouponUpload::code, CouponUpload::size)
			.containsExactly(
				org.assertj.core.groups.Tuple.tuple("a.png", "CODE-A", 4L),
				org.assertj.core.groups.Tuple.tuple("b.png", "CODE-B", 4L));
	}

	@Test
	void rejectsMismatchedFilesAndCodesBeforeCallingService() throws Exception {
		mvc.perform(multipart(COUPONS).file(image("a.png")).param("codes", "CODE-A", "CODE-B").principal(() -> "42"))
			.andExpect(status().isBadRequest())
			.andExpect(content().json("""
				{"code":"VALIDATION_FAILED","message":"codes 필드를 확인해 주세요."}
				""", JsonCompareMode.STRICT));
		verifyNoInteractions(service);
	}

	@Test
	void rejectsMissingPartsAndInvalidExpiry() throws Exception {
		mvc.perform(multipart(COUPONS).param("codes", "CODE-A").principal(() -> "42"))
			.andExpect(status().isBadRequest())
			.andExpect(content().json("""
				{"code":"VALIDATION_FAILED"}
				"""));
		mvc.perform(multipart(COUPONS).file(image("a.png")).param("codes", "CODE-A").param("expiresAt", "내일")
			.principal(() -> "42"))
			.andExpect(status().isBadRequest())
			.andExpect(content().json("""
				{"code":"VALIDATION_FAILED"}
				"""));
		verifyNoInteractions(service);
	}

	@Test
	void passesServiceErrorsThrough() throws Exception {
		when(service.register(anyLong(), anyLong(), anyList(), any())).thenThrow(GiveawayErrors.duplicateCoupon());

		mvc.perform(multipart(COUPONS).file(image("a.png")).param("codes", "CODE-A").principal(() -> "42"))
			.andExpect(status().isConflict())
			.andExpect(content().json("""
				{"code":"DUPLICATE_COUPON","message":"이미 등록된 쿠폰 코드입니다."}
				""", JsonCompareMode.STRICT));
	}

	@Test
	void showsStockWithMaskedWinner() throws Exception {
		when(service.findStock(42, 5)).thenReturn(new CouponStock(1, List.of(
			new CouponItem(11, "AVAILABLE", null, null),
			new CouponItem(12, "ASSIGNED", "개발***", Instant.parse("2027-01-31T14:59:59Z")))));

		mvc.perform(get(COUPONS).principal(() -> "42"))
			.andExpect(status().isOk())
			.andExpect(content().json("""
				{"availableCount":1,"coupons":[
				{"couponId":11,"status":"AVAILABLE","assignedTo":null,"expiresAt":null},
				{"couponId":12,"status":"ASSIGNED","assignedTo":"개발***","expiresAt":"2027-01-31T14:59:59Z"}]}
				""", JsonCompareMode.STRICT));
	}

	@Test
	void deletesCoupon() throws Exception {
		mvc.perform(delete("/api/coupons/11").principal(() -> "42"))
			.andExpect(status().isNoContent());
		verify(service).delete(42, 11);
	}

	@Test
	void reportsDeleteConflict() throws Exception {
		doThrow(GiveawayErrors.invalidState("배정 전 쿠폰만 삭제할 수 있습니다.")).when(service).delete(42, 11);

		mvc.perform(delete("/api/coupons/11").principal(() -> "42"))
			.andExpect(status().isConflict())
			.andExpect(content().json("""
				{"code":"INVALID_STATE","message":"배정 전 쿠폰만 삭제할 수 있습니다."}
				""", JsonCompareMode.STRICT));
	}

	@Test
	void rejectsRequestsWithoutAuthenticatedUser() throws Exception {
		mvc.perform(multipart(COUPONS).file(image("a.png")).param("codes", "CODE-A"))
			.andExpect(status().isUnauthorized());
		mvc.perform(get(COUPONS))
			.andExpect(status().isUnauthorized());
		mvc.perform(delete("/api/coupons/11"))
			.andExpect(status().isUnauthorized());
		verifyNoInteractions(service);
	}

	private static MockMultipartFile image(String name) {
		return new MockMultipartFile("files", name, "image/png", new byte[] {1, 2, 3, 4});
	}
}
