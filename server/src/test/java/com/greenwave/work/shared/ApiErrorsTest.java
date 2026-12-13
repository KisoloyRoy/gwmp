package com.greenwave.work.shared;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

class ApiErrorsTest {

	@Test
	void everyCodeMapsToItsStatus() {
		var errors = new ApiErrors();
		assertThat(statusOf(errors, Code.INVALID)).isEqualTo(400);
		assertThat(statusOf(errors, Code.UNAUTHORISED)).isEqualTo(401);
		assertThat(statusOf(errors, Code.FORBIDDEN)).isEqualTo(403);
		assertThat(statusOf(errors, Code.NOT_FOUND)).isEqualTo(404);
		assertThat(statusOf(errors, Code.CONFLICT)).isEqualTo(409);
		assertThat(statusOf(errors, Code.TOO_MANY)).isEqualTo(429);
	}

	private static int statusOf(ApiErrors errors, Code code) {
		return errors.handle(new AppException(code, "x")).getStatus();
	}
}
