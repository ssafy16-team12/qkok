package com.team12.platform.common.exception;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.containsString;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.json.JsonCompareMode;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;

@ExtendWith(OutputCaptureExtension.class)
class ApiExceptionHandlerTest {
	private static final String API = "/api/test-errors";
	private static final String PRIVATE_VALUE = "test-value-not-for-errors";

	private MockMvc mvc;

	@BeforeEach
	void setUp() {
		mvc = MockMvcBuilders.standaloneSetup(new TestController())
			.setControllerAdvice(new ApiExceptionHandler())
			.build();
	}

	@Test
	void preservesSuccessfulResponse() throws Exception {
		mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON).content("""
			{"title":"행사 이름"}
			"""))
			.andExpect(status().isOk())
			.andExpect(content().json("""
				{"title":"행사 이름"}
				""", JsonCompareMode.STRICT));
	}

	@Test
	void returnsValidationErrorForMalformedJson() throws Exception {
		mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON).content("{\"title\":\"" + PRIVATE_VALUE))
			.andExpect(status().isBadRequest())
			.andExpect(content().contentTypeCompatibleWith(MediaType.APPLICATION_JSON))
			.andExpect(content().json("""
				{"code":"VALIDATION_FAILED","message":"요청 형식을 확인해 주세요."}
				""", JsonCompareMode.STRICT));
	}

	@Test
	void returnsFieldNameForMissingRequiredValue() throws Exception {
		mvc.perform(get(API))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
			.andExpect(jsonPath("$.message").value("limit 필드를 확인해 주세요."));
	}

	@Test
	void returnsFieldNameForWrongParameterType() throws Exception {
		mvc.perform(get(API).param("limit", PRIVATE_VALUE))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
			.andExpect(jsonPath("$.message").value("limit 필드를 확인해 주세요."));
	}

	@Test
	void returnsRequestParameterNameForMethodValidation() throws Exception {
		mvc.perform(get(API).param("limit", "0"))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
			.andExpect(jsonPath("$.message").value("limit 필드를 확인해 주세요."));
	}

	@Test
	void returnsValidatedFieldsWithoutAnInputMapKey() throws Exception {
		mvc.perform(post(API).contentType(MediaType.APPLICATION_JSON).content("""
			{"title":"","labels":{"%s":""}}
			""".formatted(PRIVATE_VALUE)))
			.andExpect(status().isBadRequest())
			.andExpect(content().json("""
				{"code":"VALIDATION_FAILED","message":"labels, title 필드를 확인해 주세요."}
				""", JsonCompareMode.STRICT));
	}

	@Test
	void returnsGenericServerErrorWithoutLoggingExceptionDetails(CapturedOutput output) throws Exception {
		mvc.perform(get(API + "/unexpected"))
			.andExpect(status().isInternalServerError())
			.andExpect(content().json("""
				{"code":"INTERNAL_SERVER_ERROR","message":"요청 처리 중 오류가 발생했습니다."}
				""", JsonCompareMode.STRICT));

		assertThat(output.getAll()).contains("IllegalStateException").doesNotContain(PRIVATE_VALUE);
	}

	@Test
	void treatsInvalidControllerReturnValueAsServerError() throws Exception {
		mvc.perform(get(API + "/return-value"))
			.andExpect(status().isInternalServerError())
			.andExpect(jsonPath("$.code").value("INTERNAL_SERVER_ERROR"));
	}

	@Test
	void preservesMethodNotAllowedAndItsAllowHeader() throws Exception {
		mvc.perform(put(API))
			.andExpect(status().isMethodNotAllowed())
			.andExpect(header().string(HttpHeaders.ALLOW, containsString("GET")));
	}

	@Test
	void preservesExplicitStatusAndRetryAfterHeader() throws Exception {
		mvc.perform(get(API + "/retry"))
			.andExpect(status().isServiceUnavailable())
			.andExpect(header().string(HttpHeaders.RETRY_AFTER, "30"));

		mvc.perform(get(API + "/annotated"))
			.andExpect(status().isConflict());
	}

	@RestController
	class TestController {
		@PostMapping(API)
		Map<String, String> create(
			@Valid
			@RequestBody
			CreateRequest body) {
			return Map.of("title", body.title());
		}

		@GetMapping(API)
		int list(
			@RequestParam("limit")
			@Min(1)
			int maximum) {
			return maximum;
		}

		@GetMapping(API + "/unexpected")
		void unexpected() {
			throw new IllegalStateException(PRIVATE_VALUE);
		}

		@GetMapping(API + "/return-value")
		@NotBlank
		String invalidReturnValue() {
			return "";
		}

		@GetMapping(API + "/retry")
		void retryLater() {
			throw new ResponseStatusException(HttpStatus.SERVICE_UNAVAILABLE) {
				@Override
				public HttpHeaders getHeaders() {
					HttpHeaders headers = new HttpHeaders();
					headers.set(HttpHeaders.RETRY_AFTER, "30");
					return headers;
				}
			};
		}

		@GetMapping(API + "/annotated")
		void annotatedError() {
			throw new IllegalStateException(new ConflictException());
		}
	}

	record CreateRequest(@NotBlank String title, Map<String, @NotBlank String> labels) {
	}

	@ResponseStatus(HttpStatus.CONFLICT)
	static class ConflictException extends RuntimeException {
		ConflictException() {
			super("행사 상태가 충돌했습니다.");
		}
	}
}
