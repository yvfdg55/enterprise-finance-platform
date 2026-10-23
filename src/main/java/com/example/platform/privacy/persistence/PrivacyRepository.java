package com.example.platform.privacy.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.platform.privacy.domain.DataClassification;
import com.example.platform.privacy.domain.PrivacyDataCategory;
import com.example.platform.privacy.domain.PrivacyDataRequestRecord;
import com.example.platform.privacy.domain.PrivacyDispositionAction;
import com.example.platform.privacy.domain.PrivacyLegalHoldRecord;
import com.example.platform.privacy.domain.PrivacyRequestStatus;
import com.example.platform.privacy.domain.PrivacyRequestType;
import com.example.platform.privacy.domain.PrivacyRetentionMode;
import com.example.platform.privacy.domain.PrivacyRetentionPolicy;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class PrivacyRepository {

    private final JdbcTemplate jdbc;

    public PrivacyRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<PrivacyDataCategory> findCategory(String code) {
        return jdbc.query("SELECT category_code, classification, protected_from_disposition, active, updated_at "
                + "FROM privacy_data_categories WHERE category_code = ?", categoryMapper(), code).stream().findFirst();
    }

    public List<PrivacyDataCategory> listCategories() {
        return jdbc.query("SELECT category_code, classification, protected_from_disposition, active, updated_at "
                + "FROM privacy_data_categories ORDER BY category_code", categoryMapper());
    }

    public int updateClassification(String code, DataClassification classification) {
        return jdbc.update("UPDATE privacy_data_categories SET classification = ?, updated_at = CURRENT_TIMESTAMP "
                + "WHERE category_code = ? AND active = TRUE", classification.name(), code);
    }

    public List<PrivacyRetentionPolicy> listPolicies() {
        return jdbc.query("SELECT * FROM privacy_retention_policies ORDER BY category_code, version DESC", policyMapper());
    }

    public Optional<PrivacyRetentionPolicy> findPolicy(UUID id, boolean lock) {
        String sql = "SELECT * FROM privacy_retention_policies WHERE policy_id = ?" + (lock ? " FOR UPDATE" : "");
        return jdbc.query(sql, policyMapper(), id).stream().findFirst();
    }

    public Optional<PrivacyRetentionPolicy> findActivePolicy(String category) {
        return jdbc.query("SELECT * FROM privacy_retention_policies WHERE category_code = ? AND status = 'ACTIVE'",
                policyMapper(), category).stream().findFirst();
    }

    public int nextPolicyVersion(String category) {
        Integer version = jdbc.queryForObject(
                "SELECT COALESCE(MAX(version), 0) + 1 FROM privacy_retention_policies WHERE category_code = ?",
                Integer.class, category);
        return version == null ? 1 : version;
    }

    public boolean hasPendingPolicy(String category) {
        Integer count = jdbc.queryForObject("SELECT COUNT(*) FROM privacy_retention_policies "
                + "WHERE category_code = ? AND status = 'PENDING_APPROVAL'", Integer.class, category);
        return count != null && count > 0;
    }

    public void lockCategory(String category) {
        jdbc.queryForObject("SELECT category_code FROM privacy_data_categories WHERE category_code = ? FOR UPDATE",
                String.class, category);
    }

    public void insertPolicy(PrivacyRetentionPolicy policy) {
        jdbc.update("""
                INSERT INTO privacy_retention_policies(policy_id, category_code, version, status, retention_mode,
                    retention_days, disposition_action, policy_reference_code, proposed_by_user_id,
                    proposed_at, reason_code)
                VALUES (?, ?, ?, 'PENDING_APPROVAL', ?, ?, ?, ?, ?, ?, ?)
                """, policy.policyId(), policy.categoryCode(), policy.version(), policy.retentionMode().name(),
                policy.retentionDays(), policy.dispositionAction().name(), policy.policyReferenceCode(),
                policy.proposedByUserId(), Timestamp.from(policy.proposedAt()), policy.reasonCode());
    }

    public int supersedeActivePolicy(String category) {
        return jdbc.update("UPDATE privacy_retention_policies SET status = 'SUPERSEDED' "
                + "WHERE category_code = ? AND status = 'ACTIVE'", category);
    }

    public int approvePolicy(UUID policyId, UUID approverId, Instant now) {
        return jdbc.update("UPDATE privacy_retention_policies SET status = 'ACTIVE', approved_by_user_id = ?, "
                + "approved_at = ? WHERE policy_id = ? AND status = 'PENDING_APPROVAL' "
                + "AND proposed_by_user_id <> ?", approverId, Timestamp.from(now), policyId, approverId);
    }

    public int rejectPolicy(UUID policyId) {
        return jdbc.update("UPDATE privacy_retention_policies SET status = 'REJECTED' "
                + "WHERE policy_id = ? AND status = 'PENDING_APPROVAL'", policyId);
    }

    public void insertHold(PrivacyLegalHoldRecord hold) {
        jdbc.update("""
                INSERT INTO privacy_legal_holds(hold_id, category_code, resource_type, resource_id, subject_user_id,
                    legal_reference_code, hold_reason_code, placed_by_user_id, placed_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, hold.holdId(), hold.categoryCode(), hold.resourceType(), hold.resourceId(),
                hold.subjectUserId(), hold.legalReferenceCode(), hold.holdReasonCode(), hold.placedByUserId(),
                Timestamp.from(hold.placedAt()));
    }

    public Optional<PrivacyLegalHoldRecord> findHold(UUID id, boolean lock) {
        String sql = "SELECT * FROM privacy_legal_holds WHERE hold_id = ?" + (lock ? " FOR UPDATE" : "");
        return jdbc.query(sql, holdMapper(), id).stream().findFirst();
    }

    public List<PrivacyLegalHoldRecord> listHolds(boolean activeOnly) {
        String sql = "SELECT * FROM privacy_legal_holds" + (activeOnly ? " WHERE active = TRUE" : "")
                + " ORDER BY placed_at DESC, hold_id LIMIT 500";
        return jdbc.query(sql, holdMapper());
    }

    public int clearHold(UUID id, UUID actorId, Instant now, String reasonCode) {
        return jdbc.update("UPDATE privacy_legal_holds SET active = FALSE, cleared_by_user_id = ?, cleared_at = ?, "
                + "clear_reason_code = ? WHERE hold_id = ? AND active = TRUE",
                actorId, Timestamp.from(now), reasonCode, id);
    }

    public boolean hasActiveHold(String category, String resourceType, UUID resourceId, UUID subjectUserId) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM privacy_legal_holds
                WHERE active = TRUE AND category_code = ? AND (
                    (resource_type IS NULL AND resource_id IS NULL AND subject_user_id IS NULL)
                    OR (resource_type = ? AND resource_id = ?)
                    OR (subject_user_id IS NOT NULL AND subject_user_id = ?))
                """, Integer.class, category, resourceType, resourceId, subjectUserId);
        return count != null && count > 0;
    }

    public Optional<UUID> findSubjectOwner(String resourceType, UUID resourceId, UUID requesterId) {
        String sql = switch (resourceType) {
            case "IDENTITY_ACCOUNT" -> "SELECT id FROM identity_users WHERE id = ? AND id = ?";
            case "CUSTOMER_PROFILE" -> "SELECT identity_user_id FROM customer_profiles WHERE id = ? AND identity_user_id = ?";
            case "KYC_CASE" -> "SELECT applicant_user_id FROM kyc_cases WHERE id = ? AND applicant_user_id = ?";
            case "KYC_DOCUMENT" -> "SELECT c.applicant_user_id FROM kyc_documents d "
                    + "JOIN kyc_cases c ON c.id = d.case_id WHERE d.id = ? AND c.applicant_user_id = ?";
            case "AUDIT_EVENT" -> "SELECT actor_user_id FROM audit_events WHERE event_id = ? AND actor_user_id = ?";
            case "WORKFLOW_REQUEST" -> "SELECT CASE WHEN owner_user_id = ? THEN owner_user_id "
                    + "WHEN created_by_user_id = ? THEN created_by_user_id ELSE NULL END "
                    + "FROM workflow_requests WHERE request_id = ? AND (owner_user_id = ? OR created_by_user_id = ?)";
            default -> null;
        };
        if (sql == null) {
            return Optional.empty();
        }
        Object[] args = "WORKFLOW_REQUEST".equals(resourceType)
                ? new Object[] { requesterId, requesterId, resourceId, requesterId, requesterId }
                : new Object[] { resourceId, requesterId };
        List<UUID> rows = jdbc.query(sql, (rs, row) -> rs.getObject(1, UUID.class), args);
        return rows.stream().findFirst();
    }

    public Optional<Instant> findResourceCreatedAt(String resourceType, UUID resourceId) {
        String sql = switch (resourceType) {
            case "IDENTITY_ACCOUNT" -> "SELECT created_at FROM identity_users WHERE id = ?";
            case "CUSTOMER_PROFILE" -> "SELECT created_at FROM customer_profiles WHERE id = ?";
            case "KYC_CASE" -> "SELECT created_at FROM kyc_cases WHERE id = ?";
            case "KYC_DOCUMENT" -> "SELECT created_at FROM kyc_documents WHERE id = ?";
            case "AUDIT_EVENT" -> "SELECT occurred_at FROM audit_events WHERE event_id = ?";
            case "WORKFLOW_REQUEST" -> "SELECT created_at FROM workflow_requests WHERE request_id = ?";
            default -> null;
        };
        if (sql == null) {
            return Optional.empty();
        }
        return jdbc.query(sql, (rs, row) -> rs.getTimestamp(1).toInstant(), resourceId).stream().findFirst();
    }

    public void insertRequest(PrivacyDataRequestRecord request) {
        jdbc.update("""
                INSERT INTO privacy_data_requests(request_id, request_type, category_code, resource_type, resource_id,
                    subject_user_id, requested_by_user_id, reason_code, status, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'PENDING', ?)
                """, request.requestId(), request.requestType().name(), request.categoryCode(),
                request.resourceType(), request.resourceId(), request.subjectUserId(), request.requestedByUserId(),
                request.reasonCode(), Timestamp.from(request.createdAt()));
    }

    public Optional<PrivacyDataRequestRecord> findRequest(UUID id, boolean lock) {
        String sql = "SELECT * FROM privacy_data_requests WHERE request_id = ?" + (lock ? " FOR UPDATE" : "");
        return jdbc.query(sql, requestMapper(), id).stream().findFirst();
    }

    public List<PrivacyDataRequestRecord> listRequests(UUID userId, boolean readAny,
            PrivacyRequestStatus status, int page, int size, List<String> allowedCategories) {
        if (allowedCategories.isEmpty()) {
            return List.of();
        }
        String predicate = readAny ? "TRUE" : "(subject_user_id = ? OR requested_by_user_id = ?)";
        String categoriesPredicate = " AND category_code IN ("
                + String.join(",", allowedCategories.stream().map(ignored -> "?").toList()) + ")";
        String statusPredicate = status == null ? "" : " AND status = ?";
        String sql = "SELECT * FROM privacy_data_requests WHERE " + predicate + categoriesPredicate + statusPredicate
                + " ORDER BY created_at DESC, request_id LIMIT ? OFFSET ?";
        List<Object> args = new ArrayList<>();
        if (!readAny) {
            args.add(userId);
            args.add(userId);
        }
        args.addAll(allowedCategories);
        if (status != null) {
            args.add(status.name());
        }
        args.add(size);
        args.add(page * size);
        return jdbc.query(sql, requestMapper(), args.toArray());
    }

    public long countRequests(UUID userId, boolean readAny, PrivacyRequestStatus status,
            List<String> allowedCategories) {
        if (allowedCategories.isEmpty()) {
            return 0;
        }
        String predicate = readAny ? "TRUE" : "(subject_user_id = ? OR requested_by_user_id = ?)";
        String categoriesPredicate = " AND category_code IN ("
                + String.join(",", allowedCategories.stream().map(ignored -> "?").toList()) + ")";
        String statusPredicate = status == null ? "" : " AND status = ?";
        String sql = "SELECT COUNT(*) FROM privacy_data_requests WHERE " + predicate + categoriesPredicate + statusPredicate;
        List<Object> args = new ArrayList<>();
        if (!readAny) {
            args.add(userId);
            args.add(userId);
        }
        args.addAll(allowedCategories);
        if (status != null) {
            args.add(status.name());
        }
        Long total = jdbc.queryForObject(sql, Long.class, args.toArray());
        return total == null ? 0 : total;
    }

    public int decideRequest(UUID id, PrivacyRequestStatus status, UUID actorId, Instant now, String reasonCode) {
        return jdbc.update("UPDATE privacy_data_requests SET status = ?, decided_by_user_id = ?, decided_at = ?, "
                + "decision_reason_code = ? WHERE request_id = ? AND status = 'PENDING'",
                status.name(), actorId, Timestamp.from(now), reasonCode, id);
    }

    public int cancelRequest(UUID id, UUID actorId) {
        return jdbc.update("UPDATE privacy_data_requests SET status = 'CANCELLED' "
                + "WHERE request_id = ? AND requested_by_user_id = ? AND status = 'PENDING'", id, actorId);
    }

    public int fulfillRequest(UUID id, UUID actorId, Instant now, String fulfillmentCode) {
        return jdbc.update("UPDATE privacy_data_requests SET status = 'FULFILLED', fulfilled_by_user_id = ?, "
                + "fulfilled_at = ?, fulfillment_code = ? WHERE request_id = ? AND status = 'APPROVED'",
                actorId, Timestamp.from(now), fulfillmentCode, id);
    }

    private RowMapper<PrivacyDataCategory> categoryMapper() {
        return (rs, row) -> new PrivacyDataCategory(rs.getString("category_code"),
                DataClassification.valueOf(rs.getString("classification")),
                rs.getBoolean("protected_from_disposition"), rs.getBoolean("active"),
                rs.getTimestamp("updated_at").toInstant());
    }

    private RowMapper<PrivacyRetentionPolicy> policyMapper() {
        return (rs, row) -> new PrivacyRetentionPolicy(rs.getObject("policy_id", UUID.class),
                rs.getString("category_code"), rs.getInt("version"), rs.getString("status"),
                PrivacyRetentionMode.valueOf(rs.getString("retention_mode")),
                (Integer) rs.getObject("retention_days"),
                PrivacyDispositionAction.valueOf(rs.getString("disposition_action")),
                rs.getString("policy_reference_code"), rs.getObject("proposed_by_user_id", UUID.class),
                instant(rs, "proposed_at"), rs.getObject("approved_by_user_id", UUID.class),
                instant(rs, "approved_at"), rs.getString("reason_code"));
    }

    private RowMapper<PrivacyLegalHoldRecord> holdMapper() {
        return (rs, row) -> new PrivacyLegalHoldRecord(rs.getObject("hold_id", UUID.class),
                rs.getString("category_code"), rs.getString("resource_type"),
                rs.getObject("resource_id", UUID.class), rs.getObject("subject_user_id", UUID.class),
                rs.getString("legal_reference_code"), rs.getString("hold_reason_code"), rs.getBoolean("active"),
                rs.getObject("placed_by_user_id", UUID.class), instant(rs, "placed_at"),
                rs.getObject("cleared_by_user_id", UUID.class), instant(rs, "cleared_at"),
                rs.getString("clear_reason_code"));
    }

    private RowMapper<PrivacyDataRequestRecord> requestMapper() {
        return (rs, row) -> new PrivacyDataRequestRecord(rs.getObject("request_id", UUID.class),
                PrivacyRequestType.valueOf(rs.getString("request_type")), rs.getString("category_code"),
                rs.getString("resource_type"), rs.getObject("resource_id", UUID.class),
                rs.getObject("subject_user_id", UUID.class), rs.getObject("requested_by_user_id", UUID.class),
                rs.getString("reason_code"), PrivacyRequestStatus.valueOf(rs.getString("status")),
                instant(rs, "created_at"), rs.getObject("decided_by_user_id", UUID.class),
                instant(rs, "decided_at"), rs.getString("decision_reason_code"),
                rs.getObject("fulfilled_by_user_id", UUID.class), instant(rs, "fulfilled_at"),
                rs.getString("fulfillment_code"));
    }

    private Instant instant(ResultSet rs, String column) throws SQLException {
        var timestamp = rs.getTimestamp(column);
        return timestamp == null ? null : timestamp.toInstant();
    }
}
