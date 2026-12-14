package com.greenwave.work.access;

import java.util.UUID;

/**
 * A request to give a role to exactly one person or one group, at one item or (itemId null) across
 * the whole organisation.
 */
public record NewGrant(UUID roleId, UUID personId, UUID groupId, UUID itemId) {
}
