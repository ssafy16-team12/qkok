package com.team12.platform.chat.ws;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import org.springframework.test.context.DynamicPropertyRegistry;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.RSAKey;
import com.nimbusds.jose.jwk.gen.RSAKeyGenerator;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

public final class TestJwt {
	static final String ISSUER = "https://qkok.example";
	static final String AUDIENCE = "qkok";

	private final RSAKey key;
	private final Path keyFile;

	private TestJwt(RSAKey key, Path keyFile) {
		this.key = key;
		this.keyFile = keyFile;
	}

	public static TestJwt create() {
		try {
			RSAKey key = new RSAKeyGenerator(2048).keyID("test").generate();
			Path keyFile = Files.createTempFile("qkok-jwks", ".json");
			Files.writeString(keyFile, new JWKSet(key.toPublicJWK()).toString());
			keyFile.toFile().deleteOnExit();
			return new TestJwt(key, keyFile);
		} catch (JOSEException | IOException e) {
			throw new IllegalStateException(e);
		}
	}

	public Map<String, String> properties() {
		Map<String, String> properties = new LinkedHashMap<>();
		properties.put("qkok.auth.jwt.enabled", "true");
		properties.put("qkok.auth.jwt.issuer", ISSUER);
		properties.put("qkok.auth.jwt.audience", AUDIENCE);
		properties.put("qkok.auth.jwt.public-keys", keyFile.toUri().toString());
		properties.put("qkok.auth.jwt.max-lifetime", "10m");
		return properties;
	}

	public Map<String, String> issuanceProperties(Path directory) throws IOException, JOSEException {
		String encoded = Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(key.toPrivateKey().getEncoded());
		var file = Files.writeString(directory.resolve("test.pem"),
			"-----BEGIN PRIVATE KEY-----\n" + encoded + "\n-----END PRIVATE KEY-----\n");
		return Map.of("qkok.auth.jwt.issuance.key-id", key.getKeyID(),
			"qkok.auth.jwt.issuance.private-key", file.toUri().toString(),
			"qkok.auth.jwt.issuance.lifetime", "5m");
	}

	void register(DynamicPropertyRegistry registry) {
		properties().forEach((name, value) -> registry.add(name, () -> value));
	}

	String valid(long userId) {
		Instant now = Instant.now();
		return sign(userId, now.minusSeconds(10), now.plusSeconds(120));
	}

	String expired(long userId) {
		Instant now = Instant.now();
		return sign(userId, now.minusSeconds(120), now.minusSeconds(1));
	}

	String sign(long userId, Instant issuedAt, Instant expiresAt) {
		var claims = new JWTClaimsSet.Builder()
			.issuer(ISSUER)
			.audience(AUDIENCE)
			.subject(Long.toString(userId))
			.jwtID(UUID.randomUUID().toString())
			.issueTime(Date.from(issuedAt))
			.expirationTime(Date.from(expiresAt))
			.build();
		var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.RS256).keyID(key.getKeyID()).build(), claims);
		try {
			jwt.sign(new RSASSASigner(key));
		} catch (JOSEException e) {
			throw new IllegalStateException(e);
		}
		return jwt.serialize();
	}
}
