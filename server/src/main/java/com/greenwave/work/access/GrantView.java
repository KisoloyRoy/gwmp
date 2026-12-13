package com.greenwave.work.access;

import java.util.UUID;

/**
 * One grant as shown on the access screen. {@code who} is the person's or the group's name,
 * {@code role} the role name, {@code givenBy} the name of the person who gave it.
 */
public record GrantView(UUID id, String who, String role, String givenBy) {
}
