package com.greenwave.work.access;

import java.util.UUID;

/**
 * The activity payload of a grant: {@code after} of {@code grant/create} and {@code before} of
 * {@code grant/revoke}. A record (not {@code Map.of}) so null groupId/personId/itemId are written as
 * JSON nulls and every grant row, the setup seed included, has the same six keys:
 * {@code id, roleId, personId, groupId, itemId, givenBy}.
 */
record GrantSnapshot(UUID id, UUID roleId, UUID personId, UUID groupId, UUID itemId, UUID givenBy) {
}
