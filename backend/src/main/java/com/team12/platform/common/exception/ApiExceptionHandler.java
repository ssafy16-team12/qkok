package com.team12.platform.common.exception;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.jspecify.annotations.Nullable;
import org.springframework.context.annotation.Profile;
import org.springframework.core.MethodParameter;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.annotation.MergedAnnotations;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.util.StringUtils;
import org.springframework.validation.FieldError;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestCookieException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

@Profile("api")
@Order(Ordered.LOWEST_PRECEDENCE)
@RestControllerAdvice(annotations = RestController.class)
public class ApiExceptionHandler extends ResponseEntityExceptionHandler {
	private static final Pattern TOP_LEVEL_FIELD = Pattern.compile("^[^\\[.]+");
	private static final Set<Class<?>> NAMED_PARAMETERS = Set.of(
		RequestParam.class, PathVariable.class, RequestHeader.class, CookieValue.class, RequestPart.class);
	private static final ApiErrorResponse INTERNAL_ERROR = new ApiErrorResponse(
		"INTERNAL_SERVER_ERROR", "요청 처리 중 오류가 발생했습니다.");

	@ExceptionHandler(Exception.class)
	@Nullable
	ResponseEntity<Object> handleUnexpectedException(Exception exception, WebRequest request) throws Exception {
		if (exception instanceof ErrorResponse error) {
			return handleExceptionInternal(exception, null, error.getHeaders(), error.getStatusCode(), request);
		}
		if (hasExplicitStatus(exception)) {
			throw exception;
		}
		return handleExceptionInternal(exception, null, HttpHeaders.EMPTY, HttpStatus.INTERNAL_SERVER_ERROR, request);
	}

	@Override
	@Nullable
	protected ResponseEntity<Object> handleExceptionInternal(Exception exception,
		@Nullable
		Object body,
		HttpHeaders headers, HttpStatusCode status, WebRequest request) {
		// 커밋된 응답은 수정할 수 없으며, 실패 원문도 기록하지 않습니다.
		if (request instanceof ServletWebRequest servletRequest && servletRequest.getResponse() != null
			&& servletRequest.getResponse().isCommitted()) {
			return null;
		}
		if (status.value() == HttpStatus.INTERNAL_SERVER_ERROR.value()) {
			logger.error("REST 요청 처리 중 오류가 발생했습니다 (" + exception.getClass().getSimpleName() + ")");
			body = INTERNAL_ERROR;
		} else if (status.value() == HttpStatus.BAD_REQUEST.value()) {
			ApiErrorResponse validationResponse = validationResponse(exception);
			if (validationResponse != null) {
				body = validationResponse;
			}
		}
		return super.handleExceptionInternal(exception, body, headers, status, request);
	}

	@Nullable
	private ApiErrorResponse validationResponse(Exception exception) {
		Stream<String> names = switch (exception) {
			case HttpMessageNotReadableException unreadable -> Stream.empty();
			case MethodArgumentNotValidException invalid -> invalid.getFieldErrors().stream().map(FieldError::getField);
			case HandlerMethodValidationException invalid -> invalid.getParameterValidationResults().stream()
				.flatMap(result -> result instanceof ParameterErrors errors
					? errors.getFieldErrors().stream().map(FieldError::getField)
					: Stream.of(parameterName(result.getMethodParameter())));
			case MissingServletRequestParameterException missing -> Stream.of(missing.getParameterName());
			case MissingServletRequestPartException missing -> Stream.of(missing.getRequestPartName());
			case MissingRequestHeaderException missing -> Stream.of(missing.getHeaderName());
			case MissingRequestCookieException missing -> Stream.of(missing.getCookieName());
			case MethodArgumentTypeMismatchException mismatch -> Stream.of(mismatch.getName());
			default -> null;
		};
		if (names == null) {
			return null;
		}
		// 맵 키나 배열 인덱스를 응답에 복사하지 않고 최상위 필드명만 사용합니다.
		String fields = names.filter(StringUtils::hasText)
			.flatMap(name -> TOP_LEVEL_FIELD.matcher(name).results().map(result -> result.group()))
			.distinct()
			.sorted()
			.collect(Collectors.joining(", "));
		String message = StringUtils.hasText(fields) ? fields + " 필드를 확인해 주세요." : "요청 형식을 확인해 주세요.";
		return new ApiErrorResponse("VALIDATION_FAILED", message);
	}

	@Nullable
	private String parameterName(MethodParameter parameter) {
		return MergedAnnotations.from(parameter.getParameterAnnotations()).stream()
			.filter(annotation -> NAMED_PARAMETERS.contains(annotation.getType()))
			.map(annotation -> annotation.getString("name"))
			.filter(StringUtils::hasText)
			.findFirst()
			.orElse(parameter.getParameterName());
	}

	private boolean hasExplicitStatus(Throwable exception) {
		Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
		for (Throwable cause = exception; cause != null && visited.add(cause); cause = cause.getCause()) {
			if (cause instanceof ErrorResponse || AnnotatedElementUtils.hasAnnotation(cause.getClass(),
				ResponseStatus.class)) {
				return true;
			}
		}
		return false;
	}
}
