package com.greenwave.work.people;

import java.util.UUID;

public record NewPerson(String name, String email, String password, UUID managerId) {

	/** Never print the password. */
	@Override
	public String toString() {
		return "NewPerson[name=" + name + ", email=" + email + "]";
	}
}
