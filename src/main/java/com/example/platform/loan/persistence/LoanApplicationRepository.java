package com.example.platform.loan.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;

import com.example.platform.loan.domain.LoanApplicationRecord;
import com.example.platform.loan.domain.LoanApplicationStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class LoanApplicationRepository {
    private final JdbcTemplate jdbc;

    public LoanApplicationRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Optional<LoanApplicationRecord> findById(UUID id) {
        return jdbc.query("SELECT * FROM loan_applications WHERE application_id = ?", this::map, id)
                .stream().findFirst();
    }

    public Optional<LoanApplicationRecord> findByIdempotencyHash(String hash) {
        return jdbc.query("SELECT * FROM loan_applications WHERE idempotency_key_hash = ?", this::map, hash)
                .stream().findFirst();
    }

    public int insert(LoanApplicationRecord application) {
        return jdbc.update("""
                INSERT INTO loan_applications(application_id, application_number, customer_profile_id,
                    disbursement_account_id, product_code, currency_code, requested_amount, term_months,
                    purpose_code, status, workflow_request_id, idempotency_key_hash, request_hash,
                    created_by_user_id, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, application.applicationId(), application.applicationNumber(), application.customerProfileId(),
                application.disbursementAccountId(), application.productCode(), application.currencyCode(),
                application.requestedAmount(), application.termMonths(), application.purposeCode(),
                application.status().name(), application.workflowRequestId(), application.idempotencyKeyHash(),
                application.requestHash(), application.createdByUserId(), application.createdAt(), application.updatedAt());
    }

    public int submit(UUID id, UUID workflowRequestId) {
        return jdbc.update("UPDATE loan_applications SET status = 'SUBMITTED', workflow_request_id = ?, updated_at = CURRENT_TIMESTAMP "
                + "WHERE application_id = ? AND status = 'DRAFT'", workflowRequestId, id);
    }

    public int approve(UUID id) {
        return jdbc.update("UPDATE loan_applications SET status = 'APPROVED', updated_at = CURRENT_TIMESTAMP "
                + "WHERE application_id = ? AND status = 'UNDER_REVIEW'", id);
    }

    public int markUnderReview(UUID id) {
        return jdbc.update("UPDATE loan_applications SET status = 'UNDER_REVIEW', updated_at = CURRENT_TIMESTAMP "
                + "WHERE application_id = ? AND status = 'SUBMITTED'", id);
    }

    private LoanApplicationRecord map(ResultSet rs, int row) throws SQLException {
        return new LoanApplicationRecord(rs.getObject("application_id", UUID.class), rs.getString("application_number"),
                rs.getObject("customer_profile_id", UUID.class), rs.getObject("disbursement_account_id", UUID.class),
                rs.getString("product_code"), rs.getString("currency_code"), rs.getBigDecimal("requested_amount"),
                rs.getInt("term_months"), rs.getString("purpose_code"), LoanApplicationStatus.valueOf(rs.getString("status")),
                rs.getObject("workflow_request_id", UUID.class), rs.getString("idempotency_key_hash"),
                rs.getString("request_hash"), rs.getObject("created_by_user_id", UUID.class),
                rs.getTimestamp("created_at").toInstant(), rs.getTimestamp("updated_at").toInstant());
    }
}
