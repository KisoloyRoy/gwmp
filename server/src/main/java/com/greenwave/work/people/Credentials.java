package com.greenwave.work.people;

import java.util.UUID;

/** What sign-in needs. Only the sign-in code may use this; never log or return it. */
public record Credentials(UUID personId, UUID orgId, String passwordHash, boolean active) {

	@Override
	public String toString() {
		return "Credentials[personId=" + personId + ", orgId=" + orgId + "]";
	}
}
