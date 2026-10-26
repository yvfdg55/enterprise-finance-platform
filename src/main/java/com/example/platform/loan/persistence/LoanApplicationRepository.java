package com.example.platform.loan.persistence;

import java.sql.Timestamp;
import java.util.Optional;
import java.util.UUID;
import com.example.platform.loan.domain.LoanApplicationRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class LoanApplicationRepository {
    private final JdbcTemplate jdbc;

    public LoanApplicationRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void lockIdempotencyKey(String hash) {
        jdbc.queryForObject("SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtextextended(?, 0))) lock_result",
                Integer.class,
                "loan-application:" + hash);
    }

    public int insert(LoanApplicationRecord application) {
        return jdbc.update("""
                INSERT INTO loan_applications(loan_application_id, owner_identity_user_id, requested_amount,
                    currency_code, requested_term_months, workflow_request_id, idempotency_key_hash, request_hash,
                    created_by_user_id, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                ON CONFLICT (idempotency_key_hash) DO NOTHING
                """, application.loanApplicationId(), application.ownerIdentityUserId(),
                application.requestedAmount(), application.currencyCode(), application.requestedTermMonths(),
                application.workflowRequestId(), application.idempotencyKeyHash(), application.requestHash(),
                application.createdByUserId(), Timestamp.from(application.createdAt()));
    }

    public Optional<LoanApplicationRecord> findById(UUID applicationId) {
        return jdbc.query("SELECT * FROM loan_applications WHERE loan_application_id = ?",
                this::map, applicationId).stream().findFirst();
    }

    public Optional<LoanApplicationRecord> findByIdempotencyHash(String hash) {
        return jdbc.query("SELECT * FROM loan_applications WHERE idempotency_key_hash = ?",
                this::map, hash).stream().findFirst();
    }

    private LoanApplicationRecord map(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new LoanApplicationRecord(rs.getObject("loan_application_id", UUID.class),
                rs.getObject("owner_identity_user_id", UUID.class), rs.getBigDecimal("requested_amount"),
                rs.getString("currency_code"), rs.getInt("requested_term_months"),
                rs.getObject("workflow_request_id", UUID.class), rs.getString("idempotency_key_hash").trim(),
                rs.getString("request_hash").trim(), rs.getObject("created_by_user_id", UUID.class),
                rs.getTimestamp("created_at").toInstant());
    }
}
