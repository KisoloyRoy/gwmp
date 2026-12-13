package com.greenwave.work.activity;

import java.util.UUID;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import com.greenwave.work.shared.Actor;

import tools.jackson.databind.json.JsonMapper;

/**
 * Append-only record of every change. Callers pass view-like objects, never anything that
 * carries a password or hash. Must be called inside the writer's transaction.
 */
@Component
public class ActivityLog {

	private final JdbcClient jdbc;
	private final JsonMapper json;

	ActivityLog(JdbcClient jdbc, JsonMapper json) {
		this.jdbc = jdbc;
		this.json = json;
	}

	@Transactional(propagation = Propagation.MANDATORY)
	public void record(Actor actor, String entity, UUID entityId, String action, Object before, Object after) {
		record(actor.orgId(), actor.personId(), entity, entityId, action, before, after);
	}

	/** For system paths with no signed-in person (organisation creation, first admin). */
	@Transactional(propagation = Propagation.MANDATORY)
	public void record(UUID orgId, UUID actorIdOrNull, String entity, UUID entityId, String action,
			Object before, Object after) {
		jdbc.sql("""
				insert into activity(org_id, actor_id, entity, entity_id, action, before, after)
				values (?, ?, ?, ?, ?, cast(? as jsonb), cast(? as jsonb))
				""")
				.param(orgId).param(actorIdOrNull).param(entity).param(entityId).param(action)
				.param(before == null ? null : json.writeValueAsString(before))
				.param(after == null ? null : json.writeValueAsString(after))
				.update();
	}
}
