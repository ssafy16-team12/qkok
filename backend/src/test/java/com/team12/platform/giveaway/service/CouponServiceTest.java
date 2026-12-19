package com.team12.platform.giveaway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionTemplate;

import com.team12.platform.common.exception.ApiException;
import com.team12.platform.giveaway.coupon.CouponCode;
import com.team12.platform.giveaway.coupon.S3Service;
import com.team12.platform.giveaway.repository.CouponRepository;
import com.team12.platform.giveaway.repository.CouponRepository.LockedCoupon;
import com.team12.platform.giveaway.repository.GiveawayRepository;
import com.team12.platform.giveaway.repository.GiveawayRepository.GiveawayOwnership;
import com.team12.platform.giveaway.service.CouponService.CouponUpload;

class CouponServiceTest {
	private static final long HOST = 42;
	private static final long GIVEAWAY = 5;
	private static final byte[] PNG = {(byte)0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 1};

	private final GiveawayRepository giveaways = mock(GiveawayRepository.class);
	private final CouponRepository coupons = mock(CouponRepository.class);
	private final S3Service storage = mock(S3Service.class);
	private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
	private CouponService service;

	@BeforeEach
	@SuppressWarnings("unchecked")
	void setUp() {
		ObjectProvider<S3Service> provider = mock(ObjectProvider.class);
		when(provider.getIfAvailable()).thenReturn(storage);
		when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		service = new CouponService(giveaways, coupons, provider, new TransactionTemplate(transactionManager));
		givenGiveaway("RANDOM", "SCHEDULED", HOST);
		when(coupons.findExistingCodes(any())).thenReturn(Set.of());
		var keys = new AtomicInteger();
		when(storage.upload(any(), anyLong(), anyString())).thenAnswer(call -> "key-" + keys.incrementAndGet());
		var ids = new AtomicInteger(100);
		when(coupons.insertIfCodeAbsent(eq(GIVEAWAY), anyString(), anyString(), any()))
			.thenAnswer(call -> Optional.of((long)ids.incrementAndGet()));
	}

	@Test
	void uploadsImagesThenInsertsUnderGiveawayLock() {
		var expiresAt = Instant.now().plus(30, ChronoUnit.DAYS);

		var result = service.register(HOST, GIVEAWAY, List.of(upload("a.png", "CODE-A"), upload("b.png", "CODE-B")),
			expiresAt);

		assertThat(result.createdIds()).containsExactly(101L, 102L);
		assertThat(result.duplicateFileNames()).isEmpty();
		var order = inOrder(storage, giveaways, coupons);
		order.verify(storage, times(2)).upload(any(), eq((long)PNG.length), eq("image/png"));
		order.verify(giveaways).lockForCouponChange(GIVEAWAY);
		order.verify(coupons).insertIfCodeAbsent(GIVEAWAY, hash("CODE-A"), "key-1", expiresAt);
		order.verify(coupons).insertIfCodeAbsent(GIVEAWAY, hash("CODE-B"), "key-2", expiresAt);
		verify(storage, never()).delete(anyString());
	}

	@Test
	void skipsUploadForCodesAlreadyRegisteredOrRepeatedInRequest() {
		when(coupons.findExistingCodes(any())).thenReturn(Set.of(hash("OLD-CODE")));

		var result = service.register(HOST, GIVEAWAY,
			List.of(upload("a.png", "NEW-CODE"), upload("b.png", "old code"), upload("c.png", "new-code")), null);

		assertThat(result.createdIds()).containsExactly(101L);
		assertThat(result.duplicateFileNames()).containsExactly("b.png", "c.png");
		verify(storage).upload(any(), anyLong(), anyString());
	}

	@Test
	void removesUploadedImageWhenConcurrentRequestWonTheCode() {
		when(coupons.insertIfCodeAbsent(GIVEAWAY, hash("CODE-B"), "key-2", null)).thenReturn(Optional.empty());

		var result = service.register(HOST, GIVEAWAY, List.of(upload("a.png", "CODE-A"), upload("b.png", "CODE-B")),
			null);

		assertThat(result.duplicateFileNames()).containsExactly("b.png");
		verify(storage).delete("key-2");
		verify(storage, never()).delete("key-1");
	}

	@Test
	void rejectsWhenEveryCodeIsDuplicate() {
		when(coupons.findExistingCodes(any())).thenReturn(Set.of(hash("CODE-A")));

		assertError(() -> service.register(HOST, GIVEAWAY, List.of(upload("a.png", "CODE-A")), null),
			"DUPLICATE_COUPON");
		verifyNoInteractions(storage);
	}

	@Test
	void removesAllUploadedImagesWhenTransactionFails() {
		when(giveaways.lockForCouponChange(GIVEAWAY))
			.thenReturn(Optional.of(new GiveawayOwnership(GIVEAWAY, "FIRST_COME", "OPEN", HOST)));

		assertError(() -> service.register(HOST, GIVEAWAY,
			List.of(upload("a.png", "CODE-A"), upload("b.png", "CODE-B")), null), "INVALID_STATE");
		verify(storage).delete("key-1");
		verify(storage).delete("key-2");
	}

	@Test
	void rejectsNonHostAndFirstComeInProgressBeforeUploading() {
		givenGiveaway("RANDOM", "SCHEDULED", 7);
		assertError(() -> service.register(HOST, GIVEAWAY, List.of(upload("a.png", "CODE-A")), null), "FORBIDDEN");

		givenGiveaway("FIRST_COME", "OPEN", HOST);
		assertError(() -> service.register(HOST, GIVEAWAY, List.of(upload("a.png", "CODE-A")), null),
			"INVALID_STATE");

		when(giveaways.findOwnership(GIVEAWAY)).thenReturn(Optional.empty());
		assertError(() -> service.register(HOST, GIVEAWAY, List.of(upload("a.png", "CODE-A")), null), "NOT_FOUND");
		verifyNoInteractions(storage);
	}

	@Test
	void allowsCouponsForScheduledFirstComeAndClosedRandom() {
		givenGiveaway("FIRST_COME", "SCHEDULED", HOST);
		assertThat(service.register(HOST, GIVEAWAY, List.of(upload("a.png", "CODE-A")), null).createdIds())
			.hasSize(1);

		givenGiveaway("RANDOM", "CLOSED", HOST);
		assertThat(service.register(HOST, GIVEAWAY, List.of(upload("b.png", "CODE-B")), null).createdIds())
			.hasSize(1);
	}

	@Test
	void validatesInputBeforeAnyWork() {
		assertError(() -> service.register(HOST, GIVEAWAY, List.of(), null), "VALIDATION_FAILED");
		assertError(() -> service.register(HOST, GIVEAWAY,
			Collections.nCopies(CouponService.MAX_COUPONS_PER_REQUEST + 1, upload("a.png", "CODE-A")), null),
			"VALIDATION_FAILED");
		assertError(() -> service.register(HOST, GIVEAWAY, List.of(upload("a.png", "A-B")), null),
			"VALIDATION_FAILED");
		assertError(() -> service.register(HOST, GIVEAWAY, List.of(upload("a.png", "CODE-A")),
			Instant.now().minusSeconds(1)), "VALIDATION_FAILED");
		assertError(() -> service.register(HOST, GIVEAWAY, List.of(new CouponUpload("big.png",
			new ByteArrayResource(PNG), CouponService.MAX_IMAGE_BYTES + 1, "CODE-A")), null), "FILE_TOO_LARGE");
		verifyNoInteractions(storage, giveaways, coupons);
	}

	@Test
	void rejectsFilesThatAreNotPngOrJpeg() {
		var gif = new CouponUpload("a.gif", new ByteArrayResource("GIF89a..".getBytes()), 8, "CODE-A");

		assertError(() -> service.register(HOST, GIVEAWAY, List.of(gif), null), "UNSUPPORTED_MEDIA_TYPE");
		verifyNoInteractions(storage);
	}

	@Test
	void deletesAvailableCouponThenItsImage() {
		when(coupons.findGiveawayId(11)).thenReturn(Optional.of(GIVEAWAY));
		when(coupons.lock(11, GIVEAWAY)).thenReturn(Optional.of(new LockedCoupon(11, "AVAILABLE", "key-11")));
		when(coupons.deleteAvailable(11)).thenReturn(true);

		service.delete(HOST, 11);

		var order = inOrder(giveaways, coupons, storage);
		order.verify(giveaways).lockForCouponChange(GIVEAWAY);
		order.verify(coupons).lock(11, GIVEAWAY);
		order.verify(coupons).deleteAvailable(11);
		order.verify(storage).delete("key-11");
	}

	@Test
	void keepsAssignedCouponAndImage() {
		when(coupons.findGiveawayId(11)).thenReturn(Optional.of(GIVEAWAY));
		when(coupons.lock(11, GIVEAWAY)).thenReturn(Optional.of(new LockedCoupon(11, "ASSIGNED", "key-11")));

		assertError(() -> service.delete(HOST, 11), "INVALID_STATE");
		verify(coupons, never()).deleteAvailable(anyLong());
		verifyNoInteractions(storage);
	}

	@Test
	void rejectsDeleteByNonHostOrDuringFirstCome() {
		when(coupons.findGiveawayId(11)).thenReturn(Optional.of(GIVEAWAY));
		givenGiveaway("RANDOM", "SCHEDULED", 7);
		assertError(() -> service.delete(HOST, 11), "FORBIDDEN");

		givenGiveaway("FIRST_COME", "OPEN", HOST);
		assertError(() -> service.delete(HOST, 11), "INVALID_STATE");

		when(coupons.findGiveawayId(12)).thenReturn(Optional.empty());
		assertError(() -> service.delete(HOST, 12), "NOT_FOUND");
		verify(coupons, never()).lock(anyLong(), anyLong());
		verifyNoInteractions(storage);
	}

	@Test
	void hidesStockFromNonHost() {
		givenGiveaway("RANDOM", "SCHEDULED", 7);

		assertError(() -> service.findStock(HOST, GIVEAWAY), "FORBIDDEN");
		verify(coupons, never()).findByGiveaway(anyLong());
	}

	private void givenGiveaway(String type, String status, long hostId) {
		var giveaway = Optional.of(new GiveawayOwnership(GIVEAWAY, type, status, hostId));
		when(giveaways.findOwnership(GIVEAWAY)).thenReturn(giveaway);
		when(giveaways.lockForCouponChange(GIVEAWAY)).thenReturn(giveaway);
	}

	private static CouponUpload upload(String fileName, String code) {
		return new CouponUpload(fileName, new ByteArrayResource(PNG), PNG.length, code);
	}

	private static String hash(String code) {
		return CouponCode.hash(code).orElseThrow();
	}

	private static void assertError(org.assertj.core.api.ThrowableAssert.ThrowingCallable call, String code) {
		assertThatThrownBy(call)
			.isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo(code));
	}
}
