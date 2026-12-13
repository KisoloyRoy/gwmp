package com.greenwave.work.access;

import java.util.UUID;

import org.springframework.stereotype.Component;

import com.greenwave.work.groups.MembershipGuard;
import com.greenwave.work.people.DeactivationGuard;

/**
 * Stops the last organisation admin from being deactivated or removed from an admin-bearing group
 * ({@code CONFLICT}). People and Groups call it inside their own transaction, after resolving the
 * target and before changing the row (they know nothing about access: dependency inversion).
 *
 * <p>The rule itself lives in {@link LastAdmins}; this class only delegates.
 */
@Component
public class LastAdminGuard implements DeactivationGuard, MembershipGuard {

	private final LastAdmins lastAdmins;

	LastAdminGuard(LastAdmins lastAdmins) {
		this.lastAdmins = lastAdmins;
	}

	/** CONFLICT "The last admin cannot be deactivated" when personId is the last organisation admin. */
	@Override
	public void check(UUID orgId, UUID personId) {
		lastAdmins.beforeDeactivate(orgId, personId);
	}

	/** CONFLICT "The last admin cannot be removed" when this membership is the last admin's only source. */
	@Override
	public void beforeRemove(UUID orgId, UUID groupId, UUID personId) {
		lastAdmins.beforeRemoveMember(orgId, groupId, personId);
	}
}
