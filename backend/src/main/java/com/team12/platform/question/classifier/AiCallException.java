package com.team12.platform.question.classifier;

public final class AiCallException extends RuntimeException {
	private final Reason reason;

	public AiCallException(Reason reason) {
		super(reason.name());
		this.reason = reason;
	}

	public Reason reason() {
		return reason;
	}

	public enum Reason {
		TRANSIENT,
		INPUT_ERROR,
		RESPONSE_FORMAT,
		REQUEST_REJECTED;

		public static Reason fromHttpStatus(int status, boolean itemInputError) {
			if (status == 400 && itemInputError) {
				return INPUT_ERROR;
			}
			if (status == 408 || status == 429 || (status >= 500 && status < 600)) {
				return TRANSIENT;
			}
			return REQUEST_REJECTED;
		}
	}
}
