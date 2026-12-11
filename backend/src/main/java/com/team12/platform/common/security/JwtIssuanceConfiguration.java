package com.team12.platform.common.security;

import java.io.IOException;
import java.security.interfaces.RSAPrivateCrtKey;
import java.time.Clock;
import java.time.Duration;

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.Resource;
import org.springframework.security.converter.RsaKeyConverters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.util.Assert;

import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;

@Configuration(proxyBeanMethods = false)
@Profile("api")
@ConditionalOnProperty(prefix = "qkok.auth.google", name = "enabled", havingValue = "true")
@EnableConfigurationProperties(JwtIssuanceConfiguration.Settings.class)
class JwtIssuanceConfiguration {

	@Bean
	ServiceJwtIssuer serviceJwtIssuer(Settings issuance, JwtVerificationConfiguration.Settings verification) {
		Assert.isTrue(issuance.lifetime().compareTo(verification.maxLifetime()) <= 0,
			"JWT 발급 수명은 검증 최대 수명 이하여야 합니다.");
		var publicKey = JwtVerificationConfiguration.loadPublicKeys(verification.publicKeys()).get(issuance.keyId());
		Assert.notNull(publicKey, "JWT 서명 키에 대응하는 공개키가 필요합니다.");
		try (var input = issuance.privateKey().getInputStream()) {
			var privateKey = RsaKeyConverters.pkcs8().convert(input);
			if (!(privateKey instanceof RSAPrivateCrtKey rsaKey) || !publicKey.getModulus().equals(rsaKey.getModulus())
				|| !publicKey.getPublicExponent().equals(rsaKey.getPublicExponent())) {
				throw new IllegalArgumentException("JWT 개인키와 검증 공개키가 일치해야 합니다.");
			}
			var jwk = new RSAKey.Builder(publicKey).privateKey(rsaKey).keyID(issuance.keyId()).build();
			var encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(jwk)));
			return new ServiceJwtIssuer(encoder, verification.issuer(), verification.audience(), issuance.keyId(),
				issuance.lifetime(), Clock.systemUTC());
		} catch (IOException | IllegalArgumentException ex) {
			throw new IllegalArgumentException("JWT 서명용 PKCS#8 개인키를 확인해 주세요.");
		}
	}

	@ConfigurationProperties("qkok.auth.jwt.issuance")
	record Settings(Resource privateKey, String keyId, @DefaultValue("15m") Duration lifetime) {
		Settings {
			Assert.notNull(privateKey, "JWT 서명 개인키가 필요합니다.");
			Assert.hasText(keyId, "JWT 서명 키 식별자가 필요합니다.");
			Assert.isTrue(lifetime != null && lifetime.isPositive() && lifetime.getNano() == 0,
				"JWT 발급 수명은 양의 초 단위여야 합니다.");
		}
	}
}
