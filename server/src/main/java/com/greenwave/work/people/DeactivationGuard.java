package com.greenwave.work.people;

import java.util.UUID;

/** Implemented by other modules to veto a deactivation by throwing an AppException. */
public interface DeactivationGuard {

	void check(UUID orgId, UUID personId);
}
