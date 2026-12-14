package com.greenwave.work.shared;

public class AppException extends RuntimeException {

	private final Code code;

	public AppException(Code code, String message) {
		super(message);
		this.code = code;
	}

	public Code code() {
		return code;
	}
}
