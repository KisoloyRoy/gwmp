package com.greenwave.work.shared;

import java.util.List;
import java.util.Map;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

@RestControllerAdvice
public class ApiErrors {

	@ExceptionHandler(AppException.class)
	public ProblemDetail handle(AppException e) {
		var problem = ProblemDetail.forStatusAndDetail(status(e.code()), e.getMessage());
		problem.setTitle(e.code().name());
		return problem;
	}

	/** A request body that fails Bean Validation: 400 with the first problem as detail and all of them in "errors". */
	@ExceptionHandler(MethodArgumentNotValidException.class)
	public ProblemDetail handle(MethodArgumentNotValidException e) {
		List<Map<String, String>> errors = e.getBindingResult().getFieldErrors().stream()
				.map(f -> Map.of("field", f.getField(), "message", String.valueOf(f.getDefaultMessage())))
				.toList();
		var detail = errors.isEmpty() ? "Request is not valid"
				: errors.getFirst().get("field") + ": " + errors.getFirst().get("message");
		var problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
		problem.setTitle(Code.INVALID.name());
		problem.setProperty("errors", errors);
		return problem;
	}

	/** A body that is missing, is not JSON, or holds a value of the wrong type or an unknown enum name. */
	@ExceptionHandler(HttpMessageNotReadableException.class)
	public ProblemDetail handle(HttpMessageNotReadableException e) {
		var problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Request body is missing or not valid");
		problem.setTitle(Code.INVALID.name());
		return problem;
	}

	/** A path variable or query parameter of the wrong type, such as a malformed uuid. */
	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	public ProblemDetail handle(MethodArgumentTypeMismatchException e) {
		return invalid("A request parameter is not valid");
	}

	@ExceptionHandler(MissingServletRequestParameterException.class)
	public ProblemDetail handle(MissingServletRequestParameterException e) {
		return invalid("A required request parameter is missing");
	}

	@ExceptionHandler(HttpMediaTypeNotSupportedException.class)
	public ProblemDetail handle(HttpMediaTypeNotSupportedException e) {
		var problem = ProblemDetail.forStatusAndDetail(HttpStatus.UNSUPPORTED_MEDIA_TYPE,
				"Content type is not supported");
		problem.setTitle(Code.INVALID.name());
		return problem;
	}

	/** A known route called with a method it does not serve; the Allow header is kept. */
	@ExceptionHandler(HttpRequestMethodNotSupportedException.class)
	public ResponseEntity<ProblemDetail> handle(HttpRequestMethodNotSupportedException e) {
		var problem = ProblemDetail.forStatusAndDetail(HttpStatus.METHOD_NOT_ALLOWED, "Method is not supported");
		problem.setTitle(Code.INVALID.name());
		return ResponseEntity.status(HttpStatus.METHOD_NOT_ALLOWED).headers(e.getHeaders()).body(problem);
	}

	private static ProblemDetail invalid(String detail) {
		var problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, detail);
		problem.setTitle(Code.INVALID.name());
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
