package com.greenwave.work.people;

import java.util.UUID;

/** A person as others may see them. Never carries the password hash. */
public record PersonView(UUID id, String name, String email, UUID managerId, boolean active) {
}
