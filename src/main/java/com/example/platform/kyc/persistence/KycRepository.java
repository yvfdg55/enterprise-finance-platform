package com.example.platform.kyc.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.example.platform.customer.domain.CustomerType;
import com.example.platform.kyc.domain.KycCaseRecord;
import com.example.platform.kyc.domain.KycCaseStatus;
import com.example.platform.kyc.domain.KycDocumentDecision;
import com.example.platform.kyc.domain.KycDocumentRecord;
import com.example.platform.kyc.domain.KycDocumentRequestRecord;
import com.example.platform.kyc.domain.KycDocumentStatus;
import com.example.platform.kyc.domain.KycDocumentTypeRecord;
import com.example.platform.kyc.domain.KycReviewReason;
import com.example.platform.kyc.domain.KycReviewRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

@Repository
public class KycRepository {

    private final JdbcTemplate jdbc;

    public KycRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public KycCaseRecord createCase(UUID customerProfileId, UUID applicantUserId) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO kyc_cases(id, customer_profile_id, applicant_user_id) VALUES (?, ?, ?)",
                id, customerProfileId, applicantUserId);
        return findCase(id).orElseThrow();
    }

    public Optional<KycCaseRecord> findCase(UUID id) {
        return jdbc.query("""
                SELECT c.id, c.customer_profile_id, c.applicant_user_id, p.customer_type,
                       c.status, c.created_at, c.updated_at
                FROM kyc_cases c JOIN customer_profiles p ON p.id = c.customer_profile_id
                WHERE c.id = ?
                """, caseMapper(), id).stream().findFirst();
    }

    public Optional<KycCaseRecord> lockCase(UUID id) {
        return jdbc.query("""
                SELECT c.id, c.customer_profile_id, c.applicant_user_id, p.customer_type,
                       c.status, c.created_at, c.updated_at
                FROM kyc_cases c JOIN customer_profiles p ON p.id = c.customer_profile_id
                WHERE c.id = ? FOR UPDATE OF c
                """, caseMapper(), id).stream().findFirst();
    }

    public void updateCaseStatus(UUID caseId, KycCaseStatus status) {
        jdbc.update("UPDATE kyc_cases SET status = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                status.name(), caseId);
    }

    public boolean isApplicant(UUID caseId, UUID userId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM kyc_cases WHERE id = ? AND applicant_user_id = ?",
                Integer.class, caseId, userId);
        return count != null && count > 0;
    }

    public KycDocumentTypeRecord findDocumentType(String code) {
        List<KycDocumentTypeRecord> rows = jdbc.query("""
                SELECT code, applies_to_customer_type, display_message_key, max_file_size_bytes,
                       requires_expiry_date, active
                FROM kyc_document_types WHERE code = ?
                """, (rs, row) -> {
            if (!rs.getBoolean("active")) {
                return null;
            }
            String customerType = rs.getString("applies_to_customer_type");
            return new KycDocumentTypeRecord(
                    rs.getString("code"),
                    "ANY".equals(customerType) ? null : CustomerType.valueOf(customerType),
                    rs.getString("display_message_key"), rs.getLong("max_file_size_bytes"),
                    rs.getBoolean("requires_expiry_date"), Set.of(), Set.of(), Set.of());
        }, code);
        if (rows.isEmpty() || rows.getFirst() == null) {
            return null;
        }
        KycDocumentTypeRecord base = rows.getFirst();
        return new KycDocumentTypeRecord(base.code(), base.appliesTo(), base.displayMessageKey(),
                base.maxFileSizeBytes(), base.requiresExpiryDate(),
                stringSet("SELECT mime_type FROM kyc_document_type_mime_types WHERE document_type_code = ?", code),
                stringSet("SELECT field_code FROM kyc_document_type_required_fields WHERE document_type_code = ?", code),
                stringSet("SELECT field_code FROM kyc_document_type_consistency_fields WHERE document_type_code = ?", code));
    }

    public int nextDocumentVersion(UUID caseId, String documentTypeCode) {
        Integer version = jdbc.queryForObject("""
                SELECT COALESCE(MAX(version), 0) + 1
                FROM kyc_documents WHERE case_id = ? AND document_type_code = ?
                """, Integer.class, caseId, documentTypeCode);
        return version == null ? 1 : version;
    }

    public KycDocumentRecord insertDocument(
            UUID id, UUID caseId, String typeCode, int version, String storageKey,
            String mimeType, long fileSize, String sha256, UUID uploaderId) {
        jdbc.update("""
                INSERT INTO kyc_documents(id, case_id, document_type_code, version, storage_key,
                    detected_mime_type, file_size_bytes, sha256_hex, status, uploaded_by_user_id)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, 'UPLOADED', ?)
                """, id, caseId, typeCode, version, storageKey, mimeType, fileSize, sha256, uploaderId);
        return findDocument(id).orElseThrow();
    }

    public Optional<KycDocumentRecord> findDocument(UUID id) {
        return jdbc.query("""
                SELECT id, case_id, document_type_code, version, storage_key, detected_mime_type,
                       file_size_bytes, sha256_hex, status, uploaded_by_user_id, created_at, updated_at
                FROM kyc_documents WHERE id = ?
                """, documentMapper(), id).stream().findFirst();
    }

    public Optional<KycDocumentRecord> lockDocument(UUID id) {
        return jdbc.query("""
                SELECT id, case_id, document_type_code, version, storage_key, detected_mime_type,
                       file_size_bytes, sha256_hex, status, uploaded_by_user_id, created_at, updated_at
                FROM kyc_documents WHERE id = ? FOR UPDATE
                """, documentMapper(), id).stream().findFirst();
    }

    public boolean isLatestDocument(KycDocumentRecord document) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM kyc_documents
                WHERE case_id = ? AND document_type_code = ? AND version > ?
                """, Integer.class, document.caseId(), document.documentTypeCode(), document.version());
        return count != null && count == 0;
    }

    public List<KycDocumentRecord> listDocuments(UUID caseId) {
        return jdbc.query("""
                SELECT id, case_id, document_type_code, version, storage_key, detected_mime_type,
                       file_size_bytes, sha256_hex, status, uploaded_by_user_id, created_at, updated_at
                FROM kyc_documents WHERE case_id = ? ORDER BY document_type_code, version
                """, documentMapper(), caseId);
    }

    public List<KycDocumentRecord> pendingReviewDocuments() {
        return jdbc.query("""
                SELECT d.id, d.case_id, d.document_type_code, d.version, d.storage_key, d.detected_mime_type,
                       d.file_size_bytes, d.sha256_hex, d.status, d.uploaded_by_user_id, d.created_at, d.updated_at
                FROM kyc_documents d JOIN kyc_cases c ON c.id = d.case_id
                WHERE d.status = 'PENDING_REVIEW' AND c.status = 'SUBMITTED'
                ORDER BY d.created_at LIMIT 200
                """, documentMapper());
    }

    public void updateDocumentStatus(UUID id, KycDocumentStatus status) {
        jdbc.update("UPDATE kyc_documents SET status = ?, updated_at = CURRENT_TIMESTAMP WHERE id = ?",
                status.name(), id);
    }

    public void insertExtractionResult(UUID id, UUID documentId, String providerCode, String status,
            byte[] encryptedFields, java.math.BigDecimal confidence) {
        jdbc.update("""
                INSERT INTO kyc_document_extraction_results
                    (id, document_id, provider_code, result_status, encrypted_fields, confidence)
                VALUES (?, ?, ?, ?, ?, ?)
                """, id, documentId, providerCode, status, encryptedFields, confidence);
    }

    public List<byte[]> latestEncryptedExtractionFields(UUID caseId) {
        return jdbc.query("""
                SELECT e.encrypted_fields
                FROM kyc_document_extraction_results e
                JOIN kyc_documents d ON d.id = e.document_id
                WHERE d.case_id = ? AND e.encrypted_fields IS NOT NULL
                  AND d.version = (SELECT MAX(d2.version) FROM kyc_documents d2
                                   WHERE d2.case_id = d.case_id
                                     AND d2.document_type_code = d.document_type_code)
                  AND e.created_at = (SELECT MAX(e2.created_at) FROM kyc_document_extraction_results e2
                                      WHERE e2.document_id = e.document_id)
                """, (rs, row) -> rs.getBytes(1), caseId);
    }

    public void insertRuleResult(UUID id, UUID documentId, String ruleCode, String result, String source) {
        jdbc.update("""
                INSERT INTO kyc_document_rule_results(id, document_id, rule_code, result, result_source)
                VALUES (?, ?, ?, ?, ?)
                """, id, documentId, ruleCode, result, source);
    }

    public boolean hasFailedRule(UUID documentId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM kyc_document_rule_results WHERE document_id = ? AND result = 'FAIL'",
                Integer.class, documentId);
        return count != null && count > 0;
    }

    public void insertIdentityVerification(UUID id, UUID caseId, UUID documentId, String providerCode,
            String status, String source, java.math.BigDecimal confidence) {
        jdbc.update("""
                INSERT INTO kyc_identity_verification_results
                    (id, case_id, document_id, provider_code, result_status, result_source, confidence)
                VALUES (?, ?, ?, ?, ?, ?, ?)
                """, id, caseId, documentId, providerCode, status, source, confidence);
    }

    public KycReviewRecord createReview(UUID id, UUID documentId, UUID applicantId, UUID reviewerId,
            KycDocumentDecision recommendation, KycReviewReason reason) {
        jdbc.update("""
                INSERT INTO kyc_document_reviews(id, document_id, applicant_user_id, reviewer_user_id,
                    recommendation, reason_code)
                VALUES (?, ?, ?, ?, ?, ?)
                """, id, documentId, applicantId, reviewerId, recommendation.name(), reason.name());
        return findReview(id).orElseThrow();
    }

    public Optional<KycReviewRecord> findReview(UUID id) {
        return jdbc.query("""
                SELECT id, document_id, applicant_user_id, reviewer_user_id, recommendation,
                       reason_code, approval_status, approver_user_id, created_at, decided_at
                FROM kyc_document_reviews WHERE id = ?
                """, reviewMapper(), id).stream().findFirst();
    }

    public Optional<KycReviewRecord> lockReview(UUID id) {
        return jdbc.query("""
                SELECT id, document_id, applicant_user_id, reviewer_user_id, recommendation,
                       reason_code, approval_status, approver_user_id, created_at, decided_at
                FROM kyc_document_reviews WHERE id = ? FOR UPDATE
                """, reviewMapper(), id).stream().findFirst();
    }

    public boolean hasPendingReview(UUID documentId) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM kyc_document_reviews
                WHERE document_id = ? AND approval_status = 'PENDING'
                """, Integer.class, documentId);
        return count != null && count > 0;
    }

    public UUID reviewCaseId(UUID reviewId) {
        return jdbc.queryForObject("""
                SELECT d.case_id FROM kyc_document_reviews r
                JOIN kyc_documents d ON d.id = r.document_id WHERE r.id = ?
                """, UUID.class, reviewId);
    }

    public void decideReview(UUID reviewId, KycReviewRecord.ApprovalStatus status, UUID approverId) {
        jdbc.update("""
                UPDATE kyc_document_reviews SET approval_status = ?, approver_user_id = ?,
                    decided_at = CURRENT_TIMESTAMP WHERE id = ?
                """, status.name(), approverId, reviewId);
    }

    public KycDocumentRequestRecord createDocumentRequest(UUID id, UUID caseId, String typeCode,
            UUID requesterId, String reasonCode) {
        jdbc.update("""
                INSERT INTO kyc_document_requests(id, case_id, document_type_code,
                    requested_by_user_id, reason_code)
                VALUES (?, ?, ?, ?, ?)
                """, id, caseId, typeCode, requesterId, reasonCode);
        return new KycDocumentRequestRecord(id, caseId, typeCode, reasonCode, "OPEN");
    }

    public boolean hasOpenDocumentRequests(UUID caseId) {
        Integer count = jdbc.queryForObject(
                "SELECT COUNT(*) FROM kyc_document_requests WHERE case_id = ? AND request_status = 'OPEN'",
                Integer.class, caseId);
        return count != null && count > 0;
    }

    public boolean hasOpenDocumentRequest(UUID caseId, String typeCode) {
        Integer count = jdbc.queryForObject("""
                SELECT COUNT(*) FROM kyc_document_requests
                WHERE case_id = ? AND document_type_code = ? AND request_status = 'OPEN'
                """, Integer.class, caseId, typeCode);
        return count != null && count > 0;
    }

    public void fulfillOpenRequests(UUID caseId, String typeCode) {
        jdbc.update("""
                UPDATE kyc_document_requests SET request_status = 'FULFILLED', updated_at = CURRENT_TIMESTAMP
                WHERE case_id = ? AND document_type_code = ? AND request_status = 'OPEN'
                """, caseId, typeCode);
    }

    public boolean allLatestDocumentsVerified(UUID caseId) {
        Integer total = jdbc.queryForObject("SELECT COUNT(*) FROM kyc_documents WHERE case_id = ?", Integer.class, caseId);
        Integer outstanding = jdbc.queryForObject("""
                SELECT COUNT(*) FROM kyc_documents d
                WHERE d.case_id = ?
                  AND d.version = (SELECT MAX(newer.version) FROM kyc_documents newer
                                   WHERE newer.case_id = d.case_id
                                     AND newer.document_type_code = d.document_type_code)
                  AND d.status <> 'VERIFIED'
                """, Integer.class, caseId);
        return total != null && total > 0 && outstanding != null && outstanding == 0;
    }

    private Set<String> stringSet(String sql, String parameter) {
        return Set.copyOf(jdbc.query(sql, (rs, row) -> rs.getString(1), parameter));
    }

    private RowMapper<KycCaseRecord> caseMapper() {
        return (rs, row) -> new KycCaseRecord(rs.getObject("id", UUID.class),
                rs.getObject("customer_profile_id", UUID.class), rs.getObject("applicant_user_id", UUID.class),
                CustomerType.valueOf(rs.getString("customer_type")),
                KycCaseStatus.valueOf(rs.getString("status")), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private RowMapper<KycDocumentRecord> documentMapper() {
        return (rs, row) -> new KycDocumentRecord(rs.getObject("id", UUID.class),
                rs.getObject("case_id", UUID.class), rs.getString("document_type_code"), rs.getInt("version"),
                rs.getString("storage_key"), rs.getString("detected_mime_type"), rs.getLong("file_size_bytes"),
                rs.getString("sha256_hex"), KycDocumentStatus.valueOf(rs.getString("status")),
                rs.getObject("uploaded_by_user_id", UUID.class), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private RowMapper<KycReviewRecord> reviewMapper() {
        return (rs, row) -> {
            UUID approver = rs.getObject("approver_user_id", UUID.class);
            java.sql.Timestamp decidedAt = rs.getTimestamp("decided_at");
            return new KycReviewRecord(rs.getObject("id", UUID.class), rs.getObject("document_id", UUID.class),
                    rs.getObject("applicant_user_id", UUID.class), rs.getObject("reviewer_user_id", UUID.class),
                    KycDocumentDecision.valueOf(rs.getString("recommendation")),
                    KycReviewReason.valueOf(rs.getString("reason_code")),
                    KycReviewRecord.ApprovalStatus.valueOf(rs.getString("approval_status")), approver,
                    rs.getTimestamp("created_at").toInstant(), decidedAt == null ? null : decidedAt.toInstant());
        };
    }
}
