package com.greenwave.work.web;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.greenwave.work.access.Access;
import com.greenwave.work.access.Permission;
import com.greenwave.work.auth.CurrentActor;
import com.greenwave.work.people.People;
import com.greenwave.work.shared.AppException;
import com.greenwave.work.shared.Code;
import com.greenwave.work.tree.ItemView;
import com.greenwave.work.tree.Items;

@RestController
@RequestMapping("/api/items")
class ItemController {

	/** Same cap as Access.ancestorsAndSelf, a backstop against a parent cycle. */
	private static final int MAX_DEPTH = 64;

	private final CurrentActor current;
	private final Access access;
	private final Items items;
	private final People people;

	ItemController(CurrentActor current, Access access, Items items, People people) {
		this.current = current;
		this.access = access;
		this.items = items;
		this.people = people;
	}

	/** The items the caller may view, plus the titles of the ancestors they cannot view. */
	@GetMapping
	ItemList list() {
		var actor = current.require();
		var all = items.all(actor.orgId());
		var byId = new LinkedHashMap<UUID, ItemView>();
		all.forEach(i -> byId.put(i.id(), i));
		var viewable = all.stream().filter(i -> access.can(actor, Permission.WORK_VIEW, i.id())).toList();
		var viewableIds = new HashSet<UUID>();
		viewable.forEach(i -> viewableIds.add(i.id()));
		var seen = new HashSet<UUID>();
		var ancestors = new ArrayList<AncestorView>();
		for (var item : viewable) {
			var parent = item.parentId() == null ? null : byId.get(item.parentId());
			for (int depth = 0; parent != null && depth < MAX_DEPTH; depth++) {
				if (!viewableIds.contains(parent.id()) && seen.add(parent.id())) {
					ancestors.add(new AncestorView(parent.id(), parent.parentId(), parent.title()));
				}
				parent = parent.parentId() == null ? null : byId.get(parent.parentId());
			}
		}
		return new ItemList(viewable, List.copyOf(ancestors));
	}

	@PostMapping
	ResponseEntity<IdBody> create(@Valid @RequestBody NewItemRequest body) {
		var actor = current.require();
		if (body.parentId() == null) {
			access.require(actor, Permission.ORG_MANAGE, null);
		}
		else {
			// parent 404, then owner 404 (unknown or foreign), then the WORK_CREATE 403
			if (!items.exists(actor.orgId(), body.parentId())) {
				throw new AppException(Code.NOT_FOUND, "Item not found");
			}
			if (body.ownerId() != null) {
				people.get(actor, body.ownerId());
			}
			access.require(actor, Permission.WORK_CREATE, body.parentId());
		}
		var id = items.create(actor, body.title(), body.parentId(), body.ownerId());
		return Created.at("/api/items", id);
	}

	record NewItemRequest(@NotBlank @Size(max = 300) String title, UUID parentId, UUID ownerId) {
	}

	/** An item the caller cannot view, shown only so the tree can be drawn: no owner, nothing else. */
	record AncestorView(UUID id, UUID parentId, String title) {
	}

	record ItemList(List<ItemView> items, List<AncestorView> ancestors) {
	}
}
