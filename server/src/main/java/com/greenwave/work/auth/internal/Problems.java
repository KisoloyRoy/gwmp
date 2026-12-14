package com.greenwave.work.auth.internal;

import java.io.IOException;
import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import com.greenwave.work.shared.ApiErrors;
import com.greenwave.work.shared.Code;

import tools.jackson.databind.json.JsonMapper;

/** Writes ProblemDetail bodies for errors raised outside controllers (filters, security handlers). */
public final class Problems {

	private Problems() {
	}

	public static void write(HttpServletRequest request, HttpServletResponse response, JsonMapper json, Code code, String detail)
			throws IOException {
		var status = ApiErrors.status(code);
		response.setStatus(status.value());
		response.setContentType("application/problem+json");
		response.setCharacterEncoding("UTF-8");
		response.getWriter().write(json.writeValueAsString(Map.of(
				"type", "about:blank",
				"title", code.name(),
				"status", status.value(),
				"detail", detail,
				"instance", request.getRequestURI())));
	}
}
