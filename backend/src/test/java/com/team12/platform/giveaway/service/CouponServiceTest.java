package com.team12.platform.giveaway.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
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
import com.team12.platform.giveaway.coupon.TestImages;
import com.team12.platform.giveaway.repository.CouponRepository;
import com.team12.platform.giveaway.repository.CouponRepository.CouponStockRows;
import com.team12.platform.giveaway.repository.CouponRepository.LockedCoupon;
import com.team12.platform.giveaway.repository.GiveawayRepository;
import com.team12.platform.giveaway.repository.GiveawayRepository.GiveawayOwnership;
import com.team12.platform.giveaway.service.CouponService.CouponUpload;

class CouponServiceTest {
	private static final long HOST = 42;
	private static final long GIVEAWAY = 5;
	private static final byte[] PNG = TestImages.png();

	private final GiveawayRepository giveaways = mock(GiveawayRepository.class);
	private final CouponRepository coupons = mock(CouponRepository.class);
	private final CouponImageDeletionService deletions = mock(CouponImageDeletionService.class);
	private final S3Service storage = mock(S3Service.class);
	private final PlatformTransactionManager transactionManager = mock(PlatformTransactionManager.class);
	private final List<String> uploadedKeys = new ArrayList<>();
	private CouponService service;

	@BeforeEach
	@SuppressWarnings("unchecked")
	void setUp() {
		ObjectProvider<S3Service> provider = mock(ObjectProvider.class);
		when(provider.getIfAvailable()).thenReturn(storage);
		when(transactionManager.getTransaction(any())).thenReturn(new SimpleTransactionStatus());
		service = new CouponService(giveaways, coupons, deletions, provider,
			new TransactionTemplate(transactionManager));
		givenGiveaway("RANDOM", "SCHEDULED", HOST);
		when(coupons.findExistingCodes(any())).thenReturn(Set.of());
		doAnswer(call -> uploadedKeys.add(call.getArgument(0)))
			.when(storage).upload(anyString(), any(), anyLong(), anyString());
		var ids = new AtomicInteger(100);
		when(coupons.insertIfCodeAbsent(eq(GIVEAWAY), anyString(), anyString(), any()))
			.thenAnswer(call -> Optional.of((long)ids.incrementAndGet()));
		when(deletions.claimUploaded(anyString())).thenReturn(true);
	}

	@Test
	void reservesKeysBeforeUploadAndClaimsThemWithTheCouponRows() {
		var expiresAt = Instant.now().plus(30, ChronoUnit.DAYS);

		var result = service.register(HOST, GIVEAWAY, List.of(upload("a.png", "CODE-A"), upload("b.png", "CODE-B")),
			expiresAt);

		assertThat(result.createdIds()).containsExactly(101L, 102L);
		assertThat(uploadedKeys).hasSize(2).doesNotHaveDuplicates();
		var order = inOrder(deletions, storage, giveaways, coupons);
		order.verify(deletions).reserveForUpload(uploadedKeys, CouponService.UPLOAD_GRACE);
		order.verify(storage, times(2)).upload(anyString(), any(), eq((long)PNG.length), eq("image/png"));
		order.verify(giveaways).lockForCouponChange(GIVEAWAY);
		order.verify(coupons).insertIfCodeAbsent(GIVEAWAY, hash("CODE-A"), uploadedKeys.get(0), expiresAt);
		order.verify(deletions).claimUploaded(uploadedKeys.get(0));
		order.verify(coupons).insertIfCodeAbsent(GIVEAWAY, hash("CODE-B"), uploadedKeys.get(1), expiresAt);
		order.verify(deletions).claimUploaded(uploadedKeys.get(1));
		order.verify(deletions).deleteNowOrLater(List.of());
	}

	@Test
	void skipsUploadForCodesAlreadyRegisteredOrRepeatedInRequest() {
		when(coupons.findExistingCodes(any())).thenReturn(Set.of(hash("OLD-CODE")));

		var result = service.register(HOST, GIVEAWAY,
			List.of(upload("a.png", "NEW-CODE"), upload("b.png", "old code"), upload("c.png", "new-code")), null);

		assertThat(result.createdIds()).containsExactly(101L);
		assertThat(result.duplicateFileNames()).containsExactly("b.png", "c.png");
		assertThat(uploadedKeys).hasSize(1);
	}

	@Test
	void leavesImageOfCodeWonByConcurrentRequestForDeletion() {
		when(coupons.insertIfCodeAbsent(eq(GIVEAWAY), eq(hash("CODE-B")), anyString(), any()))
			.thenReturn(Optional.empty());

		var result = service.register(HOST, GIVEAWAY, List.of(upload("a.png", "CODE-A"), upload("b.png", "CODE-B")),
			null);

		assertThat(result.duplicateFileNames()).containsExactly("b.png");
		verify(deletions, never()).claimUploaded(uploadedKeys.get(1));
		verify(deletions).deleteNowOrLater(List.of(uploadedKeys.get(1)));
	}

	@Test
	void rejectsWhenEveryCodeIsDuplicate() {
		when(coupons.findExistingCodes(any())).thenReturn(Set.of(hash("CODE-A")));

		assertError(() -> service.register(HOST, GIVEAWAY, List.of(upload("a.png", "CODE-A")), null),
			"DUPLICATE_COUPON");
		verify(deletions, never()).reserveForUpload(anyCollection(), any());
		verifyNoInteractions(storage);
	}

	@Test
	void deletesEveryReservedKeyWhenTransactionFails() {
		when(giveaways.lockForCouponChange(GIVEAWAY))
			.thenReturn(Optional.of(new GiveawayOwnership(GIVEAWAY, "FIRST_COME", "OPEN", HOST)));

		assertError(() -> service.register(HOST, GIVEAWAY,
			List.of(upload("a.png", "CODE-A"), upload("b.png", "CODE-B")), null), "INVALID_STATE");
		verify(deletions).deleteNowOrLater(uploadedKeys);
	}

	@Test
	void deletesEveryReservedKeyWhenUploadFails() {
		doThrow(new IllegalStateException("S3 unavailable")).when(storage)
			.upload(anyString(), any(), anyLong(), anyString());

		assertThatThrownBy(() -> service.register(HOST, GIVEAWAY,
			List.of(upload("a.png", "CODE-A"), upload("b.png", "CODE-B")), null))
			.isInstanceOf(IllegalStateException.class);
		verify(deletions).deleteNowOrLater(argThat(keys -> keys.size() == 2));
		verify(coupons, never()).insertIfCodeAbsent(anyLong(), anyString(), anyString(), any());
	}

	@Test
	void rollsBackWhenCleanupAlreadyRemovedTheUploadedImage() {
		when(deletions.claimUploaded(anyString())).thenReturn(false);

		assertThatThrownBy(() -> service.register(HOST, GIVEAWAY, List.of(upload("a.png", "CODE-A")), null))
			.isInstanceOf(IllegalStateException.class);
		verify(transactionManager).rollback(any());
		verify(deletions).deleteNowOrLater(uploadedKeys);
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
		verifyNoInteractions(storage, deletions);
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
		verifyNoInteractions(storage, giveaways, coupons, deletions);
	}

	@Test
	void rejectsFilesThatAreNotPngOrJpeg() {
		var gif = new CouponUpload("a.gif", new ByteArrayResource("GIF89a..".getBytes()), 8, "CODE-A");

		assertError(() -> service.register(HOST, GIVEAWAY, List.of(gif), null), "UNSUPPORTED_MEDIA_TYPE");
		verifyNoInteractions(storage, deletions);
	}

	@Test
	void rejectsImagesThatCannotBeDecoded() {
		byte[] broken = TestImages.truncated(PNG);
		var upload = new CouponUpload("broken.png", new ByteArrayResource(broken), broken.length, "CODE-A");

		assertError(() -> service.register(HOST, GIVEAWAY, List.of(upload), null), "UNSUPPORTED_MEDIA_TYPE");
		verifyNoInteractions(storage, deletions);
	}

	@Test
	void schedulesImageDeletionWithTheRowDeletion() {
		when(coupons.findGiveawayId(11)).thenReturn(Optional.of(GIVEAWAY));
		when(coupons.lock(11, GIVEAWAY)).thenReturn(Optional.of(new LockedCoupon(11, "AVAILABLE", "key-11")));
		when(coupons.deleteAvailable(11)).thenReturn(true);

		service.delete(HOST, 11);

		var order = inOrder(giveaways, coupons, deletions, transactionManager);
		order.verify(giveaways).lockForCouponChange(GIVEAWAY);
		order.verify(coupons).lock(11, GIVEAWAY);
		order.verify(coupons).deleteAvailable(11);
		order.verify(deletions).schedule(List.of("key-11"));
		order.verify(transactionManager).commit(any());
		order.verify(deletions).deleteNowOrLater(List.of("key-11"));
		verifyNoInteractions(storage);
	}

	@Test
	void keepsAssignedCouponAndImage() {
		when(coupons.findGiveawayId(11)).thenReturn(Optional.of(GIVEAWAY));
		when(coupons.lock(11, GIVEAWAY)).thenReturn(Optional.of(new LockedCoupon(11, "ASSIGNED", "key-11")));

		assertError(() -> service.delete(HOST, 11), "INVALID_STATE");
		verify(coupons, never()).deleteAvailable(anyLong());
		verifyNoInteractions(storage, deletions);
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
		verifyNoInteractions(storage, deletions);
	}

	@Test
	void readsStockFromOneSnapshotAndMasksWinner() {
		when(coupons.findStock(GIVEAWAY)).thenReturn(new CouponStockRows(1, List.of(
			new CouponRepository.CouponRow(11, "AVAILABLE", null, null),
			new CouponRepository.CouponRow(12, "ASSIGNED", null, "개발자짱"))));

		var stock = service.findStock(HOST, GIVEAWAY);

		assertThat(stock.availableCount()).isEqualTo(1);
		assertThat(stock.coupons()).extracting(CouponService.CouponItem::assignedTo).containsExactly(null, "개발***");
	}

	@Test
	void hidesStockFromNonHost() {
		givenGiveaway("RANDOM", "SCHEDULED", 7);

		assertError(() -> service.findStock(HOST, GIVEAWAY), "FORBIDDEN");
		verify(coupons, never()).findStock(anyLong());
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

	private static void assertError(ThrowingCallable call, String code) {
		assertThatThrownBy(call)
			.isInstanceOfSatisfying(ApiException.class, error -> assertThat(error.code()).isEqualTo(code));
	}
}
