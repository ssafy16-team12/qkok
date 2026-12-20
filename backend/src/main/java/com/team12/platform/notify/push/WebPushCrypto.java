package com.team12.platform.notify.push;

import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.AlgorithmParameters;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.ECPrivateKeySpec;
import java.security.spec.ECPublicKeySpec;
import java.util.Arrays;
import java.util.Base64;

import javax.crypto.Cipher;
import javax.crypto.KeyAgreement;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * Web Push 메시지 암호화(RFC 8291, aes128gcm)와 VAPID 서명(RFC 8292). JDK 기본 암호 기능만 쓴다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class WebPushCrypto {
	private static final int RECORD_SIZE = 4096;
	private static final int POINT_LENGTH = 65;
	private static final int COORDINATE_LENGTH = 32;
	private static final int SALT_LENGTH = 16;
	private static final int KEY_LENGTH = 16;
	private static final int NONCE_LENGTH = 12;
	private static final int TAG_BITS = 128;
	private static final byte PADDING_DELIMITER = 2;
	private static final ECParameterSpec P256 = p256();
	private static final SecureRandom RANDOM = new SecureRandom();
	private static final Base64.Encoder BASE64URL = Base64.getUrlEncoder().withoutPadding();

	static byte[] encrypt(byte[] plaintext, byte[] userAgentPublic, byte[] authSecret) throws GeneralSecurityException {
		var generator = KeyPairGenerator.getInstance("EC");
		generator.initialize(P256);
		byte[] salt = new byte[SALT_LENGTH];
		RANDOM.nextBytes(salt);
		return encrypt(plaintext, userAgentPublic, authSecret, generator.generateKeyPair(), salt);
	}

	static byte[] encrypt(byte[] plaintext, byte[] userAgentPublic, byte[] authSecret, KeyPair serverKeys,
		byte[] salt) throws GeneralSecurityException {
		byte[] serverPublic = encodePoint((ECPublicKey)serverKeys.getPublic());
		var agreement = KeyAgreement.getInstance("ECDH");
		agreement.init(serverKeys.getPrivate());
		agreement.doPhase(publicKey(userAgentPublic), true);
		byte[] sharedSecret = agreement.generateSecret();

		byte[] keyInfo = concat("WebPush: info\0".getBytes(StandardCharsets.US_ASCII), userAgentPublic, serverPublic);
		byte[] ikm = expand(hmac(authSecret, sharedSecret), keyInfo, COORDINATE_LENGTH);
		byte[] prk = hmac(salt, ikm);
		byte[] key = expand(prk, "Content-Encoding: aes128gcm\0".getBytes(StandardCharsets.US_ASCII), KEY_LENGTH);
		byte[] nonce = expand(prk, "Content-Encoding: nonce\0".getBytes(StandardCharsets.US_ASCII), NONCE_LENGTH);

		var cipher = Cipher.getInstance("AES/GCM/NoPadding");
		cipher.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(key, "AES"), new GCMParameterSpec(TAG_BITS, nonce));
		byte[] ciphertext = cipher.doFinal(concat(plaintext, new byte[] {PADDING_DELIMITER}));

		byte[] header = ByteBuffer.allocate(SALT_LENGTH + Integer.BYTES + 1 + POINT_LENGTH)
			.put(salt).putInt(RECORD_SIZE).put((byte)POINT_LENGTH).put(serverPublic).array();
		return concat(header, ciphertext);
	}

	/**
	 * @return {@code Authorization} 헤더 값 {@code vapid t=JWT, k=공개키}
	 */
	static String vapidAuthorization(String audience, String subject, long expiresAtEpochSecond,
		ECPrivateKey privateKey, byte[] publicKey) throws GeneralSecurityException {
		String header = BASE64URL
			.encodeToString("{\"typ\":\"JWT\",\"alg\":\"ES256\"}".getBytes(StandardCharsets.UTF_8));
		String claims = BASE64URL.encodeToString("{\"aud\":\"%s\",\"exp\":%d,\"sub\":\"%s\"}"
			.formatted(audience, expiresAtEpochSecond, subject).getBytes(StandardCharsets.UTF_8));
		String unsigned = header + "." + claims;
		var signer = Signature.getInstance("SHA256withECDSAinP1363Format");
		signer.initSign(privateKey);
		signer.update(unsigned.getBytes(StandardCharsets.US_ASCII));
		return "vapid t=" + unsigned + "." + BASE64URL.encodeToString(signer.sign()) + ", k="
			+ BASE64URL.encodeToString(publicKey);
	}

	static ECPrivateKey privateKey(byte[] scalar) throws GeneralSecurityException {
		return (ECPrivateKey)KeyFactory.getInstance("EC")
			.generatePrivate(new ECPrivateKeySpec(new BigInteger(1, scalar), P256));
	}

	static ECPublicKey publicKey(byte[] uncompressedPoint) throws GeneralSecurityException {
		if (uncompressedPoint.length != POINT_LENGTH || uncompressedPoint[0] != 4) {
			throw new GeneralSecurityException("P-256 비압축 공개키가 아닙니다.");
		}
		var point = new ECPoint(
			new BigInteger(1, Arrays.copyOfRange(uncompressedPoint, 1, 1 + COORDINATE_LENGTH)),
			new BigInteger(1, Arrays.copyOfRange(uncompressedPoint, 1 + COORDINATE_LENGTH, POINT_LENGTH)));
		return (ECPublicKey)KeyFactory.getInstance("EC").generatePublic(new ECPublicKeySpec(point, P256));
	}

	static byte[] encodePoint(ECPublicKey key) {
		return concat(new byte[] {4}, unsigned(key.getW().getAffineX()), unsigned(key.getW().getAffineY()));
	}

	private static byte[] unsigned(BigInteger value) {
		byte[] raw = value.toByteArray();
		byte[] fixed = new byte[COORDINATE_LENGTH];
		int length = Math.min(raw.length, COORDINATE_LENGTH);
		System.arraycopy(raw, raw.length - length, fixed, COORDINATE_LENGTH - length, length);
		return fixed;
	}

	// HKDF-Expand에서 출력이 32바이트 이하이면 블록 하나(T(1))로 충분하다
	private static byte[] expand(byte[] prk, byte[] info, int length) throws GeneralSecurityException {
		return Arrays.copyOf(hmac(prk, concat(info, new byte[] {1})), length);
	}

	private static byte[] hmac(byte[] key, byte[] data) throws GeneralSecurityException {
		var mac = Mac.getInstance("HmacSHA256");
		mac.init(new SecretKeySpec(key, "HmacSHA256"));
		return mac.doFinal(data);
	}

	private static byte[] concat(byte[]... parts) {
		int length = 0;
		for (byte[] part : parts) {
			length += part.length;
		}
		var buffer = ByteBuffer.allocate(length);
		for (byte[] part : parts) {
			buffer.put(part);
		}
		return buffer.array();
	}

	private static ECParameterSpec p256() {
		try {
			var parameters = AlgorithmParameters.getInstance("EC");
			parameters.init(new ECGenParameterSpec("secp256r1"));
			return parameters.getParameterSpec(ECParameterSpec.class);
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("P-256 곡선을 쓸 수 없습니다.", e);
		}
	}
}
