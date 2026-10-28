package com.example.platform.loan.persistence;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.platform.loan.domain.LoanRepaymentInstallment;
import com.example.platform.loan.domain.LoanRepaymentSchedule;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class LoanRepaymentScheduleRepository {
    private final JdbcTemplate jdbc;

    public LoanRepaymentScheduleRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public Optional<LoanRepaymentSchedule> findByApplicationId(UUID applicationId) {
        List<LoanRepaymentSchedule> schedules = jdbc.query("SELECT * FROM loan_repayment_schedules WHERE application_id = ? AND superseded_at IS NULL", this::mapSchedule, applicationId);
        if (schedules.isEmpty()) return Optional.empty();
        LoanRepaymentSchedule s = schedules.getFirst();
        List<LoanRepaymentInstallment> lines = jdbc.query("SELECT * FROM loan_repayment_installments WHERE schedule_id = ? ORDER BY installment_number",
                this::mapInstallment, s.scheduleId());
        return Optional.of(new LoanRepaymentSchedule(s.scheduleId(), s.applicationId(), s.currencyCode(), s.principalAmount(),
                s.annualInterestRateBps(), s.installmentCount(), s.firstDueDate(), s.totalInterest(), s.totalPayable(),
                s.createdByUserId(), s.createdAt(), lines));
    }

    public int insertSchedule(LoanRepaymentSchedule schedule) {
        return jdbc.update("""
                INSERT INTO loan_repayment_schedules(schedule_id, application_id, currency_code, principal_amount,
                    annual_interest_rate_bps, installment_count, first_due_date, total_interest, total_payable,
                    created_by_user_id, created_at, superseded_at, supersedes_schedule_id) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NULL, NULL)
                """, schedule.scheduleId(), schedule.applicationId(), schedule.currencyCode(), schedule.principalAmount(),
                schedule.annualInterestRateBps(), schedule.installmentCount(), schedule.firstDueDate(), schedule.totalInterest(),
                schedule.totalPayable(), schedule.createdByUserId(), schedule.createdAt());
    }

    public int insertInstallment(UUID scheduleId, LoanRepaymentInstallment line) {
        return jdbc.update("""
                INSERT INTO loan_repayment_installments(installment_id, schedule_id, installment_number, due_date,
                    principal_due, interest_due, total_due, status) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, line.installmentId(), scheduleId, line.installmentNumber(), line.dueDate(), line.principalDue(),
                line.interestDue(), line.totalDue(), line.status());
    }

    private LoanRepaymentSchedule mapSchedule(ResultSet rs, int row) throws SQLException {
        return new LoanRepaymentSchedule(rs.getObject("schedule_id", UUID.class), rs.getObject("application_id", UUID.class),
                rs.getString("currency_code"), rs.getBigDecimal("principal_amount"), rs.getInt("annual_interest_rate_bps"),
                rs.getInt("installment_count"), rs.getObject("first_due_date", LocalDate.class), rs.getBigDecimal("total_interest"),
                rs.getBigDecimal("total_payable"), rs.getObject("created_by_user_id", UUID.class), rs.getTimestamp("created_at").toInstant(),
                List.of());
    }

    private LoanRepaymentInstallment mapInstallment(ResultSet rs, int row) throws SQLException {
        return new LoanRepaymentInstallment(rs.getObject("installment_id", UUID.class), rs.getInt("installment_number"),
                rs.getObject("due_date", LocalDate.class), rs.getBigDecimal("principal_due"), rs.getBigDecimal("interest_due"),
                rs.getBigDecimal("total_due"), rs.getString("status"));
    }
}
