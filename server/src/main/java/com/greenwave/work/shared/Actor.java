package com.greenwave.work.shared;

import java.util.UUID;

/** The signed-in person and the organisation they act within. */
public record Actor(UUID orgId, UUID personId) {
}
