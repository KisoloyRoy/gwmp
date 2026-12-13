package com.greenwave.work.access;

import java.util.Collection;
import java.util.EnumSet;
import java.util.Set;
import java.util.stream.Collectors;

public enum Permission {
	WORK_VIEW, WORK_CREATE, WORK_EDIT, REPORT_APPROVE, MONEY_VIEW, ACCESS_MANAGE, ORG_MANAGE;

	/** Parses the comma-separated form stored in roles.permissions; blank means none. */
	static Set<Permission> fromCsv(String csv) {
		var set = EnumSet.noneOf(Permission.class);
		if (csv != null && !csv.isBlank()) {
			for (var name : csv.split(",")) {
				set.add(Permission.valueOf(name.trim()));
			}
		}
		return set;
	}

	/** The comma-separated form stored in roles.permissions. */
	static String toCsv(Collection<Permission> permissions) {
		return permissions.stream().map(Permission::name).collect(Collectors.joining(","));
	}
}
