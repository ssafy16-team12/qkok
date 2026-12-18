package com.team12.platform.common.security;

import java.io.IOException;
import java.security.interfaces.RSAPublicKey;
import java.text.ParseException;
import java.time.Clock;
import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.Resource;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.JwtClaimNames;
import org.springframework.security.oauth2.jwt.MappedJwtClaimSetConverter;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.util.Assert;
import org.springframework.util.StringUtils;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.KeyOperation;
import com.nimbusds.jose.jwk.KeyUse;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.proc.SecurityContext;
import com.nimbusds.jwt.JWT;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.nimbusds.jwt.proc.BadJWTException;
import com.nimbusds.jwt.proc.DefaultJWTProcessor;

@Configuration(proxyBeanMethods = false)
@Profile({"api", "chat"})
@ConditionalOnProperty(prefix = "qkok.auth.jwt", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(JwtVerificationConfiguration.Settings.class)
class JwtVerificationConfiguration {
	@Bean
	JwtCookieAuthenticator jwtCookieAuthenticator(Settings settings, Optional<JwtRevocations> revocations) {
		var verifier = new JwtVerifier(decoder(settings.publicKeys()), settings, Clock.systemUTC());
		return new JwtCookieAuthenticator(verifier, revocations);
	}

	@Bean
	@ConditionalOnProperty(prefix = "qkok.auth.jwt", name = "revocation-enabled", havingValue = "true")
	JwtRevocations jwtRevocations(StringRedisTemplate redis) {
		return new JwtRevocations(redis, Clock.systemUTC());
	}

	static NimbusJwtDecoder decoder(Resource publicKeys) {
		Map<String, RSAPublicKey> keys = loadPublicKeys(publicKeys);
		var processor = new DefaultJWTProcessor<SecurityContext>() {
			@Override
			protected JWTClaimsSet extractJWTClaimsSet(JWT jwt) throws BadJWTException {
				if (!(jwt instanceof SignedJWT signedJwt)) {
					throw new BadJWTException("서비스 JWT에는 서명이 필요합니다.");
				}
				var payload = signedJwt.getPayload().toJSONObject();
				// Nimbus가 숫자형 sub를 문자열로 변환하기 전에 발급 형식을 확인합니다.
				if (payload == null || !(payload.get(JwtClaimNames.SUB) instanceof String)) {
					throw new BadJWTException("JWT sub는 문자열이어야 합니다.");
				}
				return super.extractJWTClaimsSet(jwt);
			}
		};
		processor.setJWSKeySelector((header, context) -> {
			if (!JWSAlgorithm.RS256.equals(header.getAlgorithm()) || header.getKeyID() == null) {
				return List.of();
			}
			RSAPublicKey key = keys.get(header.getKeyID());
			return key == null ? List.of() : List.of(key);
		});
		processor.setJWTClaimsSetVerifier((claims, context) -> {
			// JwtVerifier가 같은 설정과 시계로 클레임 정책을 적용합니다.
		});
		var decoder = new NimbusJwtDecoder(processor);
		decoder.setJwtValidator(jwt -> OAuth2TokenValidatorResult.success());
		decoder.setClaimSetConverter(MappedJwtClaimSetConverter.withDefaults(Map.of(
			JwtClaimNames.ISS, value -> value,
			JwtClaimNames.SUB, value -> value,
			JwtClaimNames.JTI, value -> value)));
		return decoder;
	}

	static Map<String, RSAPublicKey> loadPublicKeys(Resource resource) {
		Map<String, RSAPublicKey> keys = new HashMap<>();
		try (var input = resource.getInputStream()) {
			for (var jwk : JWKSet.load(input).getKeys()) {
				if (!(jwk instanceof RSAKey key) || key.isPrivate() || key.size() < 2048
					|| !StringUtils.hasText(key.getKeyID())
					|| (key.getAlgorithm() != null && !JWSAlgorithm.RS256.equals(key.getAlgorithm()))
					|| (key.getKeyUse() != null && !KeyUse.SIGNATURE.equals(key.getKeyUse()))
					|| (key.getKeyOperations() != null && !key.getKeyOperations().contains(KeyOperation.VERIFY))) {
					throw new IllegalArgumentException("JWT 검증에는 kid가 있는 RS256 공개키가 필요합니다.");
				}
				if (keys.putIfAbsent(key.getKeyID(), key.toRSAPublicKey()) != null) {
					throw new IllegalArgumentException("JWT 검증 공개키의 kid가 중복됩니다.");
				}
			}
		} catch (IOException | ParseException | JOSEException ex) {
			throw new IllegalArgumentException("JWT 검증 공개키 집합을 읽을 수 없습니다.");
		}
		Assert.notEmpty(keys, "JWT 검증 공개키 집합이 비어 있습니다.");
		return keys;
	}

	@ConfigurationProperties("qkok.auth.jwt")
	record Settings(
		String issuer,
		String audience,
		Resource publicKeys,
		Duration maxLifetime,
		@DefaultValue("5s") Duration issuedAtSkew) {
		Settings {
			Assert.hasText(issuer, "JWT 발급자가 필요합니다.");
			Assert.hasText(audience, "JWT 대상이 필요합니다.");
			Assert.notNull(publicKeys, "JWT 검증 공개키 집합이 필요합니다.");
			Assert.isTrue(maxLifetime != null && maxLifetime.isPositive(), "JWT 최대 수명은 양수여야 합니다.");
			Assert.isTrue(issuedAtSkew != null && !issuedAtSkew.isNegative(), "JWT 발급 시각 허용 편차는 0 이상이어야 합니다.");
		}
	}
}
