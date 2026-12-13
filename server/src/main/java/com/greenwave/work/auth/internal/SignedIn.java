package com.greenwave.work.auth.internal;

import java.io.Serial;
import java.security.Principal;
import java.util.UUID;

/**
 * The signed-in person kept in the session. Serialisable (Spring Session stores attributes as
 * bytes) and named by person id, which fills the session's principal_name index.
 */
public record SignedIn(UUID orgId, UUID personId) implements java.io.Serializable, Principal {

	@Serial
	private static final long serialVersionUID = 1L;

	@Override
	public String getName() {
		return personId.toString();
	}
}
