package com.team12.platform.persist;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.util.Assert;

/**
 * Persister 실행값. 기본값은 SPEC 17장(`persister.batchSize`, `lease.ttl` 등)을 따른다.
 *
 * @param batchSize 한 트랜잭션에 저장할 최대 채팅 수
 * @param pollInterval 새 채팅이 없을 때 다시 읽기까지 기다리는 시간
 * @param leaseTtl 방 임대 유지 시간. 연장 주기({@code qkok.persister.lease-renew-interval})보다 길어야 한다.
 * @param idleTimeout 새 채팅이 이 시간 동안 없으면 방 임대를 내려놓는다. 새 채팅이 생기면 다시 맡는다.
 * @param retryInitialDelay 일시 오류 뒤 처음 다시 시도하기까지 기다리는 시간. 실패가 이어지면 두 배씩 늘린다.
 * @param retryMaxDelay 재시도 간격의 최댓값
 * @param retryAlertAfter 재시도가 이 시간 넘게 이어지면 경보 로그를 남긴다
 * @param transactionTimeout 한 묶음 트랜잭션의 제한 시간
 * @param shutdownWait 종료 때 진행 중인 묶음을 기다리는 최대 시간
 */
@ConfigurationProperties("qkok.persister")
public record PersisterSettings(
	@DefaultValue("1000") int batchSize,
	@DefaultValue("200ms") Duration pollInterval,
	@DefaultValue("3s") Duration leaseTtl,
	@DefaultValue("10s") Duration idleTimeout,
	@DefaultValue("100ms") Duration retryInitialDelay,
	@DefaultValue("5s") Duration retryMaxDelay,
	@DefaultValue("30s") Duration retryAlertAfter,
	@DefaultValue("5s") Duration transactionTimeout,
	@DefaultValue("20s") Duration shutdownWait) {
	public PersisterSettings {
		Assert.isTrue(batchSize > 0, "Persister 묶음 크기는 1 이상이어야 합니다.");
		Assert
			.isTrue(positive(pollInterval) && positive(leaseTtl) && positive(idleTimeout) && positive(retryInitialDelay)
				&& positive(retryMaxDelay) && positive(retryAlertAfter)
				&& positive(transactionTimeout) && positive(shutdownWait), "Persister 시간 설정은 0보다 커야 합니다.");
		Assert.isTrue(transactionTimeout.toSeconds() >= 1, "Persister 트랜잭션 제한 시간은 1초 이상이어야 합니다.");
		Assert.isTrue(retryMaxDelay.compareTo(retryInitialDelay) >= 0, "Persister 재시도 최대 간격은 처음 간격 이상이어야 합니다.");
	}

	private static boolean positive(Duration value) {
		return value != null && value.isPositive();
	}
}
