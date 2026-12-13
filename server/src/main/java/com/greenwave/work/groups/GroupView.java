package com.greenwave.work.groups;

import java.util.List;
import java.util.UUID;

public record GroupView(UUID id, String name, Kind kind, UUID leadId, List<UUID> memberIds) {
}
