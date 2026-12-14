package com.greenwave.work.auth;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Whether the session and XSRF cookies carry the Secure flag. Set by COOKIE_SECURE (default true).
 * Only the literal text "false", in any case, turns it off; any other value keeps it on.
 */
@Component
public class CookieSettings {

	private final boolean secure;

	CookieSettings(@Value("${app.cookie.secure:true}") String value) {
		this.secure = !"false".equalsIgnoreCase(value);
	}

	public boolean secure() {
		return secure;
	}
}
