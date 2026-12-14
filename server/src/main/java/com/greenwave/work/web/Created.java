package com.greenwave.work.web;

import java.net.URI;
import java.util.UUID;

import org.springframework.http.ResponseEntity;

/** The 201 answer of every create route: the new id in the body and its address in Location. */
final class Created {

	private Created() {
	}

	static ResponseEntity<IdBody> at(String path, UUID id) {
		return ResponseEntity.created(URI.create(path + "/" + id)).body(new IdBody(id));
	}
}
