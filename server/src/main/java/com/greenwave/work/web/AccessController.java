package com.greenwave.work.web;

import java.util.List;
import java.util.Set;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.greenwave.work.access.Access;
import com.greenwave.work.access.GrantView;
import com.greenwave.work.access.Grants;
import com.greenwave.work.access.NewGrant;
import com.greenwave.work.access.Permission;
import com.greenwave.work.access.RoleView;
import com.greenwave.work.access.Roles;
import com.greenwave.work.auth.CurrentActor;

/** Roles and grants. Grants and Roles enforce their own rules; this class only translates. */
@RestController
class AccessController {

	private final CurrentActor current;
	private final Access access;
	private final Grants grants;
	private final Roles roles;

	AccessController(CurrentActor current, Access access, Grants grants, Roles roles) {
		this.current = current;
		this.access = access;
		this.grants = grants;
		this.roles = roles;
	}

	/** Grants made at exactly this item; no itemId means organisation-wide. */
	@GetMapping("/api/grants")
	List<GrantView> listGrants(@RequestParam(required = false) UUID itemId) {
		return grants.list(current.require(), itemId);
	}

	@PostMapping("/api/grants")
	ResponseEntity<IdBody> grant(@Valid @RequestBody GrantRequest body) {
		var id = grants.grant(current.require(),
				new NewGrant(body.roleId(), body.personId(), body.groupId(), body.itemId()));
		return Created.at("/api/grants", id);
	}

	@DeleteMapping("/api/grants/{id}")
	ResponseEntity<Void> revoke(@PathVariable UUID id) {
		grants.revoke(current.require(), id);
		return ResponseEntity.noContent().build();
	}

	/** Picker data: open to any signed-in person of the organisation. */
	@GetMapping("/api/roles")
	List<RoleView> listRoles() {
		return roles.list(current.require());
	}

	@PutMapping("/api/roles/{id}")
	RoleView updateRole(@PathVariable UUID id, @Valid @RequestBody RoleRequest body) {
		var actor = current.require();
		access.require(actor, Permission.ORG_MANAGE, null);
		return roles.update(actor, id, body.permissions());
	}

	record GrantRequest(@NotNull UUID roleId, UUID personId, UUID groupId, UUID itemId) {
	}

	record RoleRequest(@NotEmpty Set<Permission> permissions) {
	}
}
