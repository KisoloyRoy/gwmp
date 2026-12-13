package com.greenwave.work.web;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.greenwave.work.access.Access;
import com.greenwave.work.access.Permission;
import com.greenwave.work.auth.CurrentActor;
import com.greenwave.work.people.NewPerson;
import com.greenwave.work.people.People;
import com.greenwave.work.people.PersonView;

@RestController
@RequestMapping("/api/people")
class PeopleController {

	private final CurrentActor current;
	private final Access access;
	private final People people;

	PeopleController(CurrentActor current, Access access, People people) {
		this.current = current;
		this.access = access;
		this.people = people;
	}

	/** Picker data: open to any signed-in person of the organisation. */
	@GetMapping
	List<PersonView> list() {
		return people.list(current.require());
	}

	@PostMapping
	ResponseEntity<IdBody> create(@Valid @RequestBody NewPersonRequest body) {
		var actor = current.require();
		access.require(actor, Permission.ORG_MANAGE, null);
		if (body.managerId() != null) {
			people.get(actor, body.managerId()); // another organisation's person is 404, like an unknown one
		}
		var id = people.create(actor, new NewPerson(body.name(), body.email(), body.password(), body.managerId()));
		return Created.at("/api/people", id);
	}

	@PostMapping("/{id}/deactivate")
	ResponseEntity<Void> deactivate(@PathVariable UUID id) {
		var actor = current.require();
		access.require(actor, Permission.ORG_MANAGE, null);
		people.deactivate(actor, id);
		return ResponseEntity.noContent().build();
	}

	record NewPersonRequest(
			@NotBlank @Size(max = 200) String name,
			@NotBlank @Size(max = 254) String email,
			@NotNull @Size(max = 200) String password,
			UUID managerId) {

		@Override
		public String toString() {
			return "NewPersonRequest[name=" + name + ", email=" + email + "]";
		}
	}
}
