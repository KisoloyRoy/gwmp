package com.greenwave.work.shared;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class ApiErrors {

	@ExceptionHandler(AppException.class)
	public ProblemDetail handle(AppException e) {
		var problem = ProblemDetail.forStatusAndDetail(status(e.code()), e.getMessage());
		problem.setTitle(e.code().name());
		return problem;
	}

	public static HttpStatus status(Code code) {
		return switch (code) {
			case INVALID -> HttpStatus.BAD_REQUEST;
			case UNAUTHORISED -> HttpStatus.UNAUTHORIZED;
			case FORBIDDEN -> HttpStatus.FORBIDDEN;
			case NOT_FOUND -> HttpStatus.NOT_FOUND;
			case CONFLICT -> HttpStatus.CONFLICT;
			case TOO_MANY -> HttpStatus.TOO_MANY_REQUESTS;
		};
	}
}
