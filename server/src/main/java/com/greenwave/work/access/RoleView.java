package com.greenwave.work.access;

import java.util.Set;
import java.util.UUID;

public record RoleView(UUID id, String name, Set<Permission> permissions) {
}
