package com.greenwave.work.shared;

import java.util.Collection;
import java.util.Objects;
import java.util.UUID;
import java.util.stream.Collectors;

/** Helpers for passing id lists to SQL as one bound text parameter (string_to_array). */
public final class Csv {

	private Csv() {
	}

	/** The non-null ids as a comma-separated string. */
	public static String ids(Collection<UUID> ids) {
		return ids.stream().filter(Objects::nonNull).map(UUID::toString).collect(Collectors.joining(","));
	}
}
