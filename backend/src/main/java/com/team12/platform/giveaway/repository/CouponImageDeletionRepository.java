package com.team12.platform.giveaway.repository;

import java.time.Duration;
import java.util.Collection;
import java.util.List;

import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * 지워야 할 쿠폰 이미지 키 목록. 객체 삭제에 성공한 키만 지우므로 S3 장애나 재시작 뒤에도 다시 시도할 수 있다.
 */
@Repository
@Profile({"api", "persister"})
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public class CouponImageDeletionRepository {
	private final JdbcClient jdbc;

	/**
	 * @param delay 첫 삭제 시도까지 기다릴 시간. 업로드 전에 넣는 키는 등록이 끝날 시간을 둔다.
	 */
	public void schedule(Collection<String> imageKeys, Duration delay) {
		for (String key : imageKeys) {
			jdbc.sql("""
				INSERT INTO coupon_image_deletions (image_key, next_attempt_at)
				VALUES (:key, now() + make_interval(secs => :delaySeconds))
				ON CONFLICT (image_key) DO NOTHING
				""")
				.param("key", key)
				.param("delaySeconds", delay.toSeconds())
				.update();
		}
	}

	/**
	 * 객체 삭제를 마쳤거나, 업로드한 이미지가 쿠폰 행에 연결되어 더 지울 필요가 없는 키를 뺀다.
	 *
	 * @return 키가 삭제 예정에 있었으면 true. false면 정리 작업이 이미 객체를 지웠을 수 있다.
	 */
	public boolean remove(String imageKey) {
		return jdbc.sql("DELETE FROM coupon_image_deletions WHERE image_key = :key")
			.param("key", imageKey)
			.update() == 1;
	}

	public List<String> findDue(int limit) {
		return jdbc.sql("""
			SELECT image_key FROM coupon_image_deletions
			WHERE next_attempt_at <= now()
			ORDER BY next_attempt_at, image_key
			LIMIT :limit
			""")
			.param("limit", limit)
			.query(String.class)
			.list();
	}

	/**
	 * 다른 작업이 처리 중인 키는 건너뛴다. 트랜잭션 안에서 호출해야 한다.
	 */
	public boolean tryLockDue(String imageKey) {
		return jdbc.sql("""
			SELECT image_key FROM coupon_image_deletions
			WHERE image_key = :key AND next_attempt_at <= now()
			FOR UPDATE SKIP LOCKED
			""")
			.param("key", imageKey)
			.query(String.class)
			.optional()
			.isPresent();
	}

	/**
	 * 실패한 키는 1분부터 두 배씩, 최대 하루까지 늦춰 다시 시도한다.
	 */
	public void postpone(String imageKey) {
		jdbc.sql("""
			UPDATE coupon_image_deletions
			SET attempts = attempts + 1,
				next_attempt_at = now() + least(interval '1 minute' * power(2, least(attempts, 11)), interval '1 day')
			WHERE image_key = :key
			""")
			.param("key", imageKey)
			.update();
	}
}
