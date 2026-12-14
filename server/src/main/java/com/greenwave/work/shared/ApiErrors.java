package com.greenwave.work.shared;

import java.sql.SQLException;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class ApiErrors {

	private static final Logger LOG = LoggerFactory.getLogger(ApiErrors.class);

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

	/** An unknown route; the same body whether or not the caller is signed in. */
	@ExceptionHandler(NoResourceFoundException.class)
	public ProblemDetail handle(NoResourceFoundException e) {
		var problem = ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Not found");
		problem.setTitle(Code.NOT_FOUND.name());
		return problem;
	}

	/**
	 * Anything unexpected: 500 with a generic body. Spring Security's exceptions are rethrown so its
	 * filters answer them; framework exceptions that already know their status keep it. The log has
	 * the stack but never a database message, which can hold row data.
	 */
	@ExceptionHandler(Exception.class)
	public ResponseEntity<ProblemDetail> handleUnexpected(Exception e) throws Exception {
		if (e instanceof AccessDeniedException || e instanceof AuthenticationException) {
			throw e;
		}
		if (e instanceof ErrorResponse known) {
			return ResponseEntity.status(known.getStatusCode()).headers(known.getHeaders()).body(known.getBody());
		}
		if (e instanceof DataIntegrityViolationException) {
			var sqlState = e.getCause() instanceof SQLException sql ? sql.getSQLState() : "unknown";
			LOG.error("Data integrity violation ({}), SQLSTATE {}", e.getClass().getName(), sqlState);
		}
		else {
			LOG.error("Unhandled exception", e);
		}
		var problem = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR, "Something went wrong");
		problem.setTitle("INTERNAL_ERROR");
		return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR).body(problem);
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
