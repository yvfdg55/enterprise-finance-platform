package com.example.platform.audit.persistence;

import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.example.platform.audit.domain.AuditEventRecord;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.audit.domain.AuditSearchCriteria;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class AuditEventRepository {

    private final NamedParameterJdbcTemplate jdbc;

    public AuditEventRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(AuditEventRecord event) {
        jdbc.update("""
                INSERT INTO audit_events(
                    event_id, event_type, actor_type, actor_user_id, source, request_id, correlation_id,
                    operation_id, subject_type, subject_id, related_subject_id, previous_state,
                    new_state, outcome, reason_code, result_code)
                VALUES (
                    :eventId, :eventType, :actorType, :actorUserId, :source, :requestId, :correlationId,
                    :operationId, :subjectType, :subjectId, :relatedSubjectId, :previousState,
                    :newState, :outcome, :reasonCode, :resultCode)
                """, parameters(event));
    }

    public long count(AuditSearchCriteria criteria) {
        Query query = query(criteria);
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM audit_events" + query.where(),
                query.parameters(), Long.class);
        return count == null ? 0 : count;
    }

    public List<AuditEventRecord> search(AuditSearchCriteria criteria) {
        Query query = query(criteria);
        MapSqlParameterSource parameters = query.parameters()
                .addValue("limit", criteria.size())
                .addValue("offset", (long) criteria.page() * criteria.size());
        return jdbc.query("""
                SELECT event_id, event_type, occurred_at, actor_type, actor_user_id, source,
                       request_id, correlation_id, operation_id, subject_type, subject_id,
                       related_subject_id, previous_state, new_state, outcome, reason_code, result_code
                FROM audit_events
                """ + query.where() + " ORDER BY occurred_at DESC, event_id DESC LIMIT :limit OFFSET :offset",
                parameters, (rs, row) -> new AuditEventRecord(
                        rs.getObject("event_id", UUID.class), rs.getString("event_type"),
                        rs.getTimestamp("occurred_at").toInstant(), rs.getString("actor_type"),
                        rs.getObject("actor_user_id", UUID.class), rs.getString("source"),
                        rs.getString("request_id"), rs.getString("correlation_id"),
                        rs.getObject("operation_id", UUID.class), rs.getString("subject_type"),
                        rs.getObject("subject_id", UUID.class), rs.getObject("related_subject_id", UUID.class),
                        rs.getString("previous_state"), rs.getString("new_state"),
                        AuditOutcome.valueOf(rs.getString("outcome")), rs.getString("reason_code"),
                        rs.getString("result_code")));
    }

    private Query query(AuditSearchCriteria criteria) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        MapSqlParameterSource params = new MapSqlParameterSource();
        if (criteria.eventType() != null) {
            where.append(" AND event_type = :eventType");
            params.addValue("eventType", criteria.eventType());
        }
        if (criteria.actorUserId() != null) {
            where.append(" AND actor_user_id = :actorUserId");
            params.addValue("actorUserId", criteria.actorUserId());
        }
        if (criteria.from() != null) {
            where.append(" AND occurred_at >= :fromTime AND occurred_at < :toTime");
            params.addValue("fromTime", Timestamp.from(criteria.from()));
            params.addValue("toTime", Timestamp.from(criteria.to()));
        }
        if (criteria.correlationId() != null) {
            where.append(" AND correlation_id = :correlationId");
            params.addValue("correlationId", criteria.correlationId());
        }
        if (criteria.requestId() != null) {
            where.append(" AND request_id = :requestId");
            params.addValue("requestId", criteria.requestId());
        }
        return new Query(where.toString(), params);
    }

    private MapSqlParameterSource parameters(AuditEventRecord event) {
        return new MapSqlParameterSource()
                .addValue("eventId", event.eventId())
                .addValue("eventType", event.eventType())
                .addValue("actorType", event.actorType())
                .addValue("actorUserId", event.actorUserId())
                .addValue("source", event.source())
                .addValue("requestId", event.requestId())
                .addValue("correlationId", event.correlationId())
                .addValue("operationId", event.operationId())
                .addValue("subjectType", event.subjectType())
                .addValue("subjectId", event.subjectId())
                .addValue("relatedSubjectId", event.relatedSubjectId())
                .addValue("previousState", event.previousState())
                .addValue("newState", event.newState())
                .addValue("outcome", event.outcome().name())
                .addValue("reasonCode", event.reasonCode())
                .addValue("resultCode", event.resultCode());
    }

    private record Query(String where, MapSqlParameterSource parameters) { }
}
