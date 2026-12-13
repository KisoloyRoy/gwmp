package com.greenwave.work.auth;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class CookieSettingsTest {

	@Test void onlyTheLiteralFalseTurnsSecureOff() {
		assertThat(new CookieSettings("false").secure()).isFalse();
		assertThat(new CookieSettings("FALSE").secure()).isFalse();
		assertThat(new CookieSettings("False").secure()).isFalse();
	}

	@Test void anythingElseKeepsSecureOn() {
		assertThat(new CookieSettings("true").secure()).isTrue();
		assertThat(new CookieSettings("banana").secure()).isTrue();
		assertThat(new CookieSettings("0").secure()).isTrue();
		assertThat(new CookieSettings("").secure()).isTrue();
		assertThat(new CookieSettings(" false").secure()).isTrue();
	}
}
