package com.team12.platform.notify.push;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.Signature;
import java.util.Arrays;
import java.util.Base64;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class WebPushCryptoTest {
	// RFC 8291 Appendix A
	private static final String PLAINTEXT = "V2hlbiBJIGdyb3cgdXAsIEkgd2FudCB0byBiZSBhIHdhdGVybWVsb24";
	private static final String AS_PUBLIC = "BP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27mlmlMoZIIg"
		+ "Dll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8";
	private static final String AS_PRIVATE = "yfWPiYE-n46HLnH0KqZOF1fJJU3MYrct3AELtAQ-oRw";
	private static final String UA_PUBLIC = "BCVxsr7N_eNgVRqvHtD0zTZsEc6-VV-JvLexhqUzORcx"
		+ "aOzi6-AYWXvTBHm4bjyPjs7Vd8pZGH6SRpkNtoIAiw4";
	private static final String SALT = "DGv6ra1nlYgDCS1FRnbzlw";
	private static final String AUTH = "BTBZMqHH6r4Tts7J_aSIgg";
	private static final String HEADER = "DGv6ra1nlYgDCS1FRnbzlwAAEABBBP4z9KsN6nGRTbVYI_c7VJSPQTBtkgcy27ml"
		+ "mlMoZIIgDll6e3vCYLocInmYWAmS6TlzAC8wEqKK6PBru3jl7A8";
	private static final String CIPHERTEXT = "8pfeW0KbunFT06SuDKoJH9Ql87S1QUrdirN6GcG7sFz1y1sqLgVi1VhjVkHsUoEs"
		+ "bI_0LpXMuGvnzQ";
	private static final int HEADER_LENGTH = 86;

	@Test
	@DisplayName("RFC 8291 예시 값으로 암호화하면 RFC의 결과와 같다")
	void matchesRfc8291Example() throws Exception {
		var serverKeys = new KeyPair(WebPushCrypto.publicKey(decode(AS_PUBLIC)),
			WebPushCrypto.privateKey(decode(AS_PRIVATE)));

		byte[] result = WebPushCrypto.encrypt(decode(PLAINTEXT), decode(UA_PUBLIC), decode(AUTH), serverKeys,
			decode(SALT));

		assertThat(Arrays.copyOf(result, HEADER_LENGTH)).isEqualTo(decode(HEADER));
		assertThat(Arrays.copyOfRange(result, HEADER_LENGTH, result.length)).isEqualTo(decode(CIPHERTEXT));
	}

	@Test
	@DisplayName("VAPID 토큰은 공개키로 검증되는 ES256 서명을 가진다")
	void signsVapidToken() throws Exception {
		String header = WebPushCrypto.vapidAuthorization("https://push.example", "mailto:a@b.c", 1_800_000_000L,
			WebPushCrypto.privateKey(decode(AS_PRIVATE)), decode(AS_PUBLIC));

		assertThat(header).startsWith("vapid t=").endsWith(", k=" + AS_PUBLIC);
		String jwt = header.substring("vapid t=".length(), header.indexOf(", k="));
		String[] parts = jwt.split("\\.");
		assertThat(new String(decode(parts[1]), StandardCharsets.UTF_8))
			.isEqualTo("{\"aud\":\"https://push.example\",\"exp\":1800000000,\"sub\":\"mailto:a@b.c\"}");
		var verifier = Signature.getInstance("SHA256withECDSAinP1363Format");
		verifier.initVerify(WebPushCrypto.publicKey(decode(AS_PUBLIC)));
		verifier.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
		assertThat(verifier.verify(decode(parts[2]))).isTrue();
	}

	private static byte[] decode(String value) {
		return Base64.getUrlDecoder().decode(value);
	}
}
