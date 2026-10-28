package com.example.platform.loan.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.Optional;
import java.util.UUID;

import com.example.platform.loan.domain.LoanCreditAssessmentRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class LoanCreditAssessmentRepository {
    private final JdbcTemplate jdbc;

    public LoanCreditAssessmentRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Optional<LoanCreditAssessmentRecord> findByApplicationId(UUID applicationId) {
        return jdbc.query("SELECT * FROM loan_credit_assessments WHERE application_id = ?", this::map, applicationId)
                .stream().findFirst();
    }

    public int insert(LoanCreditAssessmentRecord assessment) {
        return jdbc.update("""
                INSERT INTO loan_credit_assessments(assessment_id, application_id, monthly_income,
                    monthly_obligations, requested_amount, debt_to_income_ratio, score, risk_band, outcome,
                    approval_tier, maximum_approved_amount, assessed_by_user_id, assessed_at, rationale_code)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, assessment.assessmentId(), assessment.applicationId(), assessment.monthlyIncome(),
                assessment.monthlyObligations(), assessment.requestedAmount(), assessment.debtToIncomeRatio(),
                assessment.score(), assessment.riskBand(), assessment.outcome(), assessment.approvalTier(),
                assessment.maximumApprovedAmount(), assessment.assessedByUserId(), assessment.assessedAt(),
                assessment.rationaleCode());
    }

    private LoanCreditAssessmentRecord map(ResultSet rs, int row) throws SQLException {
        return new LoanCreditAssessmentRecord(rs.getObject("assessment_id", UUID.class),
                rs.getObject("application_id", UUID.class), rs.getBigDecimal("monthly_income"),
                rs.getBigDecimal("monthly_obligations"), rs.getBigDecimal("requested_amount"),
                rs.getBigDecimal("debt_to_income_ratio"), rs.getInt("score"), rs.getString("risk_band"),
                rs.getString("outcome"), rs.getString("approval_tier"), rs.getBigDecimal("maximum_approved_amount"),
                rs.getObject("assessed_by_user_id", UUID.class), rs.getTimestamp("assessed_at").toInstant(),
                rs.getString("rationale_code"));
    }
}
