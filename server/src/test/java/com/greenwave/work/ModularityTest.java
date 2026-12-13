package com.greenwave.work;

import org.junit.jupiter.api.Test;
import org.springframework.modulith.core.ApplicationModules;

class ModularityTest {

	@Test
	void modulesKeepTheirBoundaries() {
		ApplicationModules.of(WorkApplication.class).verify();
	}
}
