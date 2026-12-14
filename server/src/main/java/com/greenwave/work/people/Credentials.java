package com.greenwave.work.people;

import java.util.UUID;

/** Internal to the people module; the hash never leaves it. */
record Credentials(UUID personId, UUID orgId, String passwordHash, boolean active) {

	@Override
	public String toString() {
		return "Credentials[personId=" + personId + ", orgId=" + orgId + "]";
	}
}
