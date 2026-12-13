package com.greenwave.work.web;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.greenwave.work.access.Access;
import com.greenwave.work.access.Permission;
import com.greenwave.work.auth.CurrentActor;
import com.greenwave.work.groups.GroupView;
import com.greenwave.work.groups.Groups;
import com.greenwave.work.groups.Kind;

@RestController
@RequestMapping("/api/groups")
class GroupController {

	private final CurrentActor current;
	private final Access access;
	private final Groups groups;

	GroupController(CurrentActor current, Access access, Groups groups) {
		this.current = current;
		this.access = access;
		this.groups = groups;
	}

	/** Picker data: open to any signed-in person of the organisation. */
	@GetMapping
	List<GroupView> list() {
		return groups.list(current.require());
	}

	@PostMapping
	ResponseEntity<IdBody> create(@Valid @RequestBody NewGroupRequest body) {
		var actor = current.require();
		access.require(actor, Permission.ORG_MANAGE, null);
		var id = groups.create(actor, body.name(), body.kind(), body.leadId());
		return Created.at("/api/groups", id);
	}

	@PostMapping("/{id}/members")
	ResponseEntity<Void> addMember(@PathVariable UUID id, @Valid @RequestBody MemberRequest body) {
		var actor = current.require();
		access.require(actor, Permission.ORG_MANAGE, null);
		groups.addMember(actor, id, body.personId());
		return ResponseEntity.noContent().build();
	}

	/** Membership of a group that holds grants is a grant, so this needs organisation-wide ORG_MANAGE and nothing weaker. */
	@DeleteMapping("/{id}/members/{personId}")
	ResponseEntity<Void> removeMember(@PathVariable UUID id, @PathVariable UUID personId) {
		var actor = current.require();
		access.require(actor, Permission.ORG_MANAGE, null);
		groups.removeMember(actor, id, personId);
		return ResponseEntity.noContent().build();
	}

	record NewGroupRequest(@NotBlank @Size(max = 200) String name, @NotNull Kind kind, UUID leadId) {
	}

	record MemberRequest(@NotNull UUID personId) {
	}
}
