package com.greenwave.work.tree;

import java.util.UUID;

/** A work item as others may see it. */
public record ItemView(UUID id, UUID parentId, String title, UUID ownerId) {
}
