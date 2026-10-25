package com.example.platform.kyc.application;

import java.util.UUID;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Internal eligibility signal only; it never returns KYC document content or extracted fields. */
@Service
public class KycAccountEligibilityQuery {

    private final JdbcTemplate jdbc;

    public KycAccountEligibilityQuery(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional(readOnly = true)
    public boolean hasCurrentApprovedCase(UUID customerProfileId) {
        Integer eligible = jdbc.queryForObject("""
                SELECT COUNT(*)
                FROM (
                    SELECT c.id, c.status
                    FROM kyc_cases c
                    WHERE c.customer_profile_id = ?
                    ORDER BY c.created_at DESC, c.id DESC
                    LIMIT 1
                ) current_case
                WHERE current_case.status = 'APPROVED'
                  AND EXISTS (SELECT 1 FROM kyc_documents d WHERE d.case_id = current_case.id)
                  AND NOT EXISTS (
                      SELECT 1 FROM kyc_documents d
                      WHERE d.case_id = current_case.id
                        AND d.version = (
                            SELECT MAX(latest.version) FROM kyc_documents latest
                            WHERE latest.case_id = d.case_id
                              AND latest.document_type_code = d.document_type_code)
                        AND d.status <> 'VERIFIED'
                  )
                  AND NOT EXISTS (
                      SELECT 1 FROM kyc_document_requests r
                      WHERE r.case_id = current_case.id AND r.request_status = 'OPEN'
                  )
                """, Integer.class, customerProfileId);
        return eligible != null && eligible == 1;
    }

    /** Compliance restriction check kept separate from KYC approval. */
    @Transactional(readOnly = true)
    public boolean hasAccountOpeningRestriction(UUID customerProfileId) {
        Integer restricted = jdbc.queryForObject("""
                SELECT COUNT(*) FROM compliance_restrictions
                WHERE customer_profile_id = ? AND status = 'ACTIVE'
                  AND restriction_type IN ('ACCOUNT_OPENING', 'FULL_SERVICE')
                """, Integer.class, customerProfileId);
        return restricted != null && restricted > 0;
    }
}
