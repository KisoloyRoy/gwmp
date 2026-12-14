package com.greenwave.work.groups;

import java.util.UUID;

/** Runs inside the caller's transaction before a person leaves a group; throw AppException to refuse. */
public interface MembershipGuard {

	void beforeRemove(UUID orgId, UUID groupId, UUID personId);
}
