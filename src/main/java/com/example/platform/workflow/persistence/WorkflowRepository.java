package com.example.platform.workflow.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.platform.workflow.domain.WorkflowPolicyRecord;
import com.example.platform.workflow.domain.WorkflowPolicyStepRecord;
import com.example.platform.workflow.domain.WorkflowRequestRecord;
import com.example.platform.workflow.domain.WorkflowRequestStepRecord;
import com.example.platform.workflow.domain.WorkflowRequestStatus;
import com.example.platform.workflow.domain.WorkflowStepStatus;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class WorkflowRepository {

    private static final RowMapper<WorkflowRequestRecord> REQUEST_MAPPER = WorkflowRepository::mapRequest;
    private final NamedParameterJdbcTemplate jdbc;

    public WorkflowRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<WorkflowPolicyRecord> findPolicy(String policyCode) {
        List<WorkflowPolicyRecord> policies = jdbc.query("""
                SELECT policy_id, policy_code, request_type, resource_type, requester_authority,
                       default_expiry_minutes, enabled
                FROM workflow_policies WHERE policy_code = :policyCode
                """, new MapSqlParameterSource("policyCode", policyCode), (rs, row) -> mapPolicy(rs));
        return policies.stream().findFirst().map(this::withPolicySteps);
    }

    public List<WorkflowPolicyRecord> listPolicies() {
        List<WorkflowPolicyRecord> policies = jdbc.query("""
                SELECT policy_id, policy_code, request_type, resource_type, requester_authority,
                       default_expiry_minutes, enabled
                FROM workflow_policies ORDER BY policy_code
                """, new MapSqlParameterSource(), (rs, row) -> mapPolicy(rs));
        return policies.stream().map(this::withPolicySteps).toList();
    }

    public void insertPolicy(WorkflowPolicyRecord policy) {
        jdbc.update("""
                INSERT INTO workflow_policies(policy_id, policy_code, request_type, resource_type,
                    requester_authority, default_expiry_minutes, enabled)
                VALUES (:id, :code, :requestType, :resourceType, :requesterAuthority, :expiryMinutes, :enabled)
                """, policyParameters(policy));
        insertPolicySteps(policy);
    }

    public int updatePolicy(WorkflowPolicyRecord policy) {
        int changed = jdbc.update("""
                UPDATE workflow_policies
                SET request_type = :requestType, resource_type = :resourceType,
                    requester_authority = :requesterAuthority, default_expiry_minutes = :expiryMinutes,
                    enabled = :enabled, updated_at = CURRENT_TIMESTAMP
                WHERE policy_id = :id
                """, policyParameters(policy));
        if (changed == 1) {
            jdbc.update("DELETE FROM workflow_policy_steps WHERE policy_id = :id",
                    new MapSqlParameterSource("id", policy.policyId()));
            insertPolicySteps(policy);
        }
        return changed;
    }

    public Optional<WorkflowRequestRecord> findRequest(UUID requestId, boolean lock) {
        String sql = """
                SELECT request_id, policy_id, policy_code, request_type, resource_type, resource_id,
                       owner_user_id, created_by_user_id, reason_code, status, current_step,
                       created_at, expires_at, decision_by_user_id, decision_at, decision_reason_code,
                       cancelled_by_user_id, cancelled_at, cancellation_reason_code
                FROM workflow_requests WHERE request_id = :requestId
                """ + (lock ? " FOR UPDATE" : "");
        return jdbc.query(sql, new MapSqlParameterSource("requestId", requestId), REQUEST_MAPPER)
                .stream().findFirst();
    }

    public List<WorkflowRequestStepRecord> findRequestSteps(UUID requestId) {
        return jdbc.query("""
                SELECT step_order, required_authority, status, approver_user_id, decision_at, decision_reason_code
                FROM workflow_request_steps WHERE request_id = :requestId ORDER BY step_order
                """, new MapSqlParameterSource("requestId", requestId), (rs, row) -> new WorkflowRequestStepRecord(
                rs.getInt("step_order"), rs.getString("required_authority"),
                WorkflowStepStatus.valueOf(rs.getString("status")),
                rs.getObject("approver_user_id", UUID.class), instant(rs, "decision_at"),
                rs.getString("decision_reason_code")));
    }

    public void insertRequest(WorkflowRequestRecord request) {
        jdbc.update("""
                INSERT INTO workflow_requests(request_id, policy_id, policy_code, request_type, resource_type,
                    resource_id, owner_user_id, created_by_user_id, reason_code, status, current_step, expires_at)
                VALUES (:requestId, :policyId, :policyCode, :requestType, :resourceType, :resourceId,
                    :ownerUserId, :creatorId, :reasonCode, 'PENDING', 1, :expiresAt)
                """, new MapSqlParameterSource()
                .addValue("requestId", request.requestId())
                .addValue("policyId", request.policyId())
                .addValue("policyCode", request.policyCode())
                .addValue("requestType", request.requestType())
                .addValue("resourceType", request.resourceType())
                .addValue("resourceId", request.resourceId())
                .addValue("ownerUserId", request.ownerUserId())
                .addValue("creatorId", request.createdByUserId())
                .addValue("reasonCode", request.reasonCode())
                .addValue("expiresAt", Timestamp.from(request.expiresAt())));
    }

    public void insertRequestSteps(UUID requestId, List<WorkflowPolicyStepRecord> steps) {
        for (WorkflowPolicyStepRecord step : steps) {
            jdbc.update("""
                    INSERT INTO workflow_request_steps(request_id, step_order, required_authority)
                    VALUES (:requestId, :stepOrder, :authority)
                    """, new MapSqlParameterSource()
                    .addValue("requestId", requestId)
                    .addValue("stepOrder", step.stepOrder())
                    .addValue("authority", step.approverAuthority()));
        }
    }

    public long countVisible(UUID actorId, boolean readAny, List<String> authorities,
            WorkflowRequestStatus status) {
        Query query = listQuery(actorId, readAny, authorities, status);
        Long count = jdbc.queryForObject("SELECT COUNT(*) FROM workflow_requests" + query.where(),
                query.parameters(), Long.class);
        return count == null ? 0 : count;
    }

    public List<WorkflowRequestRecord> listVisible(UUID actorId, boolean readAny, List<String> authorities,
            WorkflowRequestStatus status, int page, int size) {
        Query query = listQuery(actorId, readAny, authorities, status);
        MapSqlParameterSource params = query.parameters()
                .addValue("limit", size)
                .addValue("offset", (long) page * size);
        return jdbc.query("""
                SELECT request_id, policy_id, policy_code, request_type, resource_type, resource_id,
                       owner_user_id, created_by_user_id, reason_code, status, current_step,
                       created_at, expires_at, decision_by_user_id, decision_at, decision_reason_code,
                       cancelled_by_user_id, cancelled_at, cancellation_reason_code
                FROM workflow_requests
                """ + query.where() + " ORDER BY created_at DESC, request_id DESC LIMIT :limit OFFSET :offset",
                params, REQUEST_MAPPER);
    }

    public boolean hasApproverActed(UUID requestId, UUID actorId) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM workflow_request_steps
                WHERE request_id = :requestId AND approver_user_id = :actorId
                """, new MapSqlParameterSource().addValue("requestId", requestId).addValue("actorId", actorId),
                Integer.class);
        return count != null && count > 0;
    }

    public int approveStep(UUID requestId, int stepOrder, UUID actorId, Instant at, String reasonCode) {
        return jdbc.update("""
                UPDATE workflow_request_steps
                SET status = 'APPROVED', approver_user_id = :actorId, decision_at = :at,
                    decision_reason_code = :reasonCode
                WHERE request_id = :requestId AND step_order = :stepOrder AND status = 'PENDING'
                """, decisionParameters(requestId, stepOrder, actorId, at, reasonCode));
    }

    public int rejectStep(UUID requestId, int stepOrder, UUID actorId, Instant at, String reasonCode) {
        return jdbc.update("""
                UPDATE workflow_request_steps
                SET status = 'REJECTED', approver_user_id = :actorId, decision_at = :at,
                    decision_reason_code = :reasonCode
                WHERE request_id = :requestId AND step_order = :stepOrder AND status = 'PENDING'
                """, decisionParameters(requestId, stepOrder, actorId, at, reasonCode));
    }

    public int advanceRequest(UUID requestId, int nextStep) {
        return jdbc.update("""
                UPDATE workflow_requests SET current_step = :nextStep
                WHERE request_id = :requestId AND status = 'PENDING'
                """, new MapSqlParameterSource().addValue("requestId", requestId).addValue("nextStep", nextStep));
    }

    public int finishDecision(UUID requestId, WorkflowRequestStatus status, UUID actorId,
            Instant at, String reasonCode) {
        return jdbc.update("""
                UPDATE workflow_requests SET status = :status, decision_by_user_id = :actorId,
                    decision_at = :at, decision_reason_code = :reasonCode
                WHERE request_id = :requestId AND status = 'PENDING'
                """, new MapSqlParameterSource().addValue("requestId", requestId)
                .addValue("status", status.name()).addValue("actorId", actorId)
                .addValue("at", Timestamp.from(at)).addValue("reasonCode", reasonCode));
    }

    public int cancelRequest(UUID requestId, UUID actorId, Instant at, String reasonCode) {
        return jdbc.update("""
                UPDATE workflow_requests SET status = 'CANCELLED', cancelled_by_user_id = :actorId,
                    cancelled_at = :at, cancellation_reason_code = :reasonCode
                WHERE request_id = :requestId AND status = 'PENDING'
                """, new MapSqlParameterSource().addValue("requestId", requestId)
                .addValue("actorId", actorId).addValue("at", Timestamp.from(at)).addValue("reasonCode", reasonCode));
    }

    public int expireRequest(UUID requestId, Instant at) {
        return jdbc.update("""
                UPDATE workflow_requests SET status = 'CANCELLED', cancelled_by_user_id = NULL,
                    cancelled_at = :at, cancellation_reason_code = 'EXPIRED'
                WHERE request_id = :requestId AND status = 'PENDING' AND expires_at <= :at
                """, new MapSqlParameterSource().addValue("requestId", requestId)
                .addValue("at", Timestamp.from(at)));
    }

    public int cancelPendingSteps(UUID requestId) {
        return jdbc.update("""
                UPDATE workflow_request_steps SET status = 'CANCELLED'
                WHERE request_id = :requestId AND status = 'PENDING'
                """, new MapSqlParameterSource("requestId", requestId));
    }

    public List<WorkflowRequestRecord> lockExpired(Instant now, int limit) {
        return jdbc.query("""
                SELECT request_id, policy_id, policy_code, request_type, resource_type, resource_id,
                       owner_user_id, created_by_user_id, reason_code, status, current_step,
                       created_at, expires_at, decision_by_user_id, decision_at, decision_reason_code,
                       cancelled_by_user_id, cancelled_at, cancellation_reason_code
                FROM workflow_requests
                WHERE status = 'PENDING' AND expires_at <= :now
                ORDER BY expires_at, request_id
                LIMIT :limit FOR UPDATE SKIP LOCKED
                """, new MapSqlParameterSource().addValue("now", Timestamp.from(now)).addValue("limit", limit),
                REQUEST_MAPPER);
    }

    private Query listQuery(UUID actorId, boolean readAny, List<String> authorities,
            WorkflowRequestStatus status) {
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        MapSqlParameterSource params = new MapSqlParameterSource();
        if (status != null) {
            where.append(" AND status = :status");
            params.addValue("status", status.name());
        }
        if (!readAny) {
            params.addValue("actorId", actorId);
            String visibility = "(created_by_user_id = :actorId OR owner_user_id = :actorId";
            if (!authorities.isEmpty()) {
                visibility += " OR EXISTS (SELECT 1 FROM workflow_request_steps s "
                        + "WHERE s.request_id = workflow_requests.request_id "
                        + "AND s.step_order = workflow_requests.current_step AND s.status = 'PENDING' "
                        + "AND s.required_authority IN (:authorities))";
                params.addValue("authorities", authorities);
            }
            where.append(" AND ").append(visibility).append(")");
        }
        return new Query(where.toString(), params);
    }

    private WorkflowPolicyRecord withPolicySteps(WorkflowPolicyRecord policy) {
        List<WorkflowPolicyStepRecord> steps = jdbc.query("""
                SELECT step_order, approver_authority FROM workflow_policy_steps
                WHERE policy_id = :policyId ORDER BY step_order
                """, new MapSqlParameterSource("policyId", policy.policyId()),
                (rs, row) -> new WorkflowPolicyStepRecord(rs.getInt("step_order"), rs.getString("approver_authority")));
        return new WorkflowPolicyRecord(policy.policyId(), policy.policyCode(), policy.requestType(),
                policy.resourceType(), policy.requesterAuthority(), policy.defaultExpiryMinutes(),
                policy.enabled(), steps);
    }

    private void insertPolicySteps(WorkflowPolicyRecord policy) {
        for (WorkflowPolicyStepRecord step : policy.steps()) {
            jdbc.update("""
                    INSERT INTO workflow_policy_steps(policy_id, step_order, approver_authority)
                    VALUES (:policyId, :stepOrder, :authority)
                    """, new MapSqlParameterSource().addValue("policyId", policy.policyId())
                    .addValue("stepOrder", step.stepOrder()).addValue("authority", step.approverAuthority()));
        }
    }

    private MapSqlParameterSource policyParameters(WorkflowPolicyRecord policy) {
        return new MapSqlParameterSource().addValue("id", policy.policyId())
                .addValue("code", policy.policyCode()).addValue("requestType", policy.requestType())
                .addValue("resourceType", policy.resourceType())
                .addValue("requesterAuthority", policy.requesterAuthority())
                .addValue("expiryMinutes", policy.defaultExpiryMinutes()).addValue("enabled", policy.enabled());
    }

    private MapSqlParameterSource decisionParameters(UUID requestId, int stepOrder, UUID actorId,
            Instant at, String reasonCode) {
        return new MapSqlParameterSource().addValue("requestId", requestId).addValue("stepOrder", stepOrder)
                .addValue("actorId", actorId).addValue("at", Timestamp.from(at)).addValue("reasonCode", reasonCode);
    }

    private static WorkflowPolicyRecord mapPolicy(ResultSet rs) throws SQLException {
        return new WorkflowPolicyRecord(rs.getObject("policy_id", UUID.class), rs.getString("policy_code"),
                rs.getString("request_type"), rs.getString("resource_type"), rs.getString("requester_authority"),
                rs.getInt("default_expiry_minutes"), rs.getBoolean("enabled"), List.of());
    }

    private static WorkflowRequestRecord mapRequest(ResultSet rs, int row) throws SQLException {
        return new WorkflowRequestRecord(rs.getObject("request_id", UUID.class),
                rs.getObject("policy_id", UUID.class), rs.getString("policy_code"), rs.getString("request_type"),
                rs.getString("resource_type"), rs.getObject("resource_id", UUID.class),
                rs.getObject("owner_user_id", UUID.class), rs.getObject("created_by_user_id", UUID.class),
                rs.getString("reason_code"), WorkflowRequestStatus.valueOf(rs.getString("status")),
                rs.getInt("current_step"), instant(rs, "created_at"), instant(rs, "expires_at"),
                rs.getObject("decision_by_user_id", UUID.class), instant(rs, "decision_at"),
                rs.getString("decision_reason_code"), rs.getObject("cancelled_by_user_id", UUID.class),
                instant(rs, "cancelled_at"), rs.getString("cancellation_reason_code"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        Timestamp timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }

    private record Query(String where, MapSqlParameterSource parameters) { }
}
