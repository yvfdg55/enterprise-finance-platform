package com.example.platform.loan.persistence;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class LoanLifecycleRepository {
    private final JdbcTemplate jdbc;
    public LoanLifecycleRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }
    public Optional<UUID> findLoanAssetAccount(String product, String currency) { return jdbc.query("SELECT loan_asset_account_id FROM loan_ledger_account_mappings WHERE product_code=? AND currency_code=?", (r,n)->r.getObject(1,UUID.class), product,currency).stream().findFirst(); }
    public Optional<Disbursement> findDisbursementForUpdate(UUID applicationId) { return jdbc.query("SELECT disbursement_id,ledger_entry_id,amount FROM loan_disbursements WHERE application_id=? FOR UPDATE", (r,n)->new Disbursement(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getBigDecimal(3)),applicationId).stream().findFirst(); }
    public int insertDisbursement(UUID id, UUID application, UUID customer, UUID asset, UUID entry, String currency, BigDecimal amount, UUID actor, Instant at) { return jdbc.update("INSERT INTO loan_disbursements(disbursement_id,application_id,customer_account_id,loan_asset_account_id,ledger_entry_id,currency_code,amount,created_by_user_id,created_at) VALUES (?,?,?,?,?,?,?,?,?)",id,application,customer,asset,entry,currency,amount,actor,Timestamp.from(at)); }
    public Optional<Installment> findInstallmentForUpdate(UUID installmentId) { return jdbc.query("SELECT i.installment_id,i.schedule_id,s.application_id,i.total_due,i.principal_due,i.interest_due,i.status,i.due_date FROM loan_repayment_installments i JOIN loan_repayment_schedules s ON s.schedule_id=i.schedule_id WHERE i.installment_id=? FOR UPDATE", (r,n)->new Installment(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getBigDecimal(4),r.getBigDecimal(5),r.getBigDecimal(6),r.getString(7),r.getObject(8,LocalDate.class)),installmentId).stream().findFirst(); }
    public Optional<Payment> findPaymentByKey(String keyHash) { return jdbc.query("SELECT p.payment_id,p.installment_id,p.ledger_entry_id,p.amount,p.principal_amount,p.interest_amount,p.paid_at,i.status FROM loan_installment_payments p JOIN loan_repayment_installments i ON i.installment_id=p.installment_id WHERE p.idempotency_key_hash=?", (r,n)->new Payment(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,UUID.class),r.getBigDecimal(4),r.getBigDecimal(5),r.getBigDecimal(6),r.getTimestamp(7).toInstant(),r.getString(8)),keyHash).stream().findFirst(); }
    public BigDecimal paidAmount(UUID installmentId) { BigDecimal x=jdbc.queryForObject("SELECT COALESCE(SUM(amount),0) FROM loan_installment_payments WHERE installment_id=?",BigDecimal.class,installmentId); return x==null?BigDecimal.ZERO:x; }
    public int insertPayment(UUID id, UUID application, UUID installment, UUID customer, UUID entry, String key, String currency, BigDecimal amount, BigDecimal principal, BigDecimal interest, Instant at) { return jdbc.update("INSERT INTO loan_installment_payments(payment_id,application_id,installment_id,customer_account_id,ledger_entry_id,idempotency_key_hash,currency_code,amount,principal_amount,interest_amount,paid_at) VALUES (?,?,?,?,?,?,?,?,?,?,?)",id,application,installment,customer,entry,key,currency,amount,principal,interest,Timestamp.from(at)); }
    public int updateInstallment(UUID installment, String status, Instant paidAt) { return jdbc.update("UPDATE loan_repayment_installments SET status=?,paid_at=? WHERE installment_id=?",status,paidAt==null?null:Timestamp.from(paidAt),installment); }
    public List<Overdue> findDueOverdue(LocalDate asOf) { return jdbc.query("SELECT i.installment_id,s.application_id,i.due_date FROM loan_repayment_installments i JOIN loan_repayment_schedules s ON s.schedule_id=i.schedule_id WHERE i.status IN ('DUE','PARTIALLY_PAID') AND i.due_date < ? ORDER BY i.due_date FOR UPDATE SKIP LOCKED",(r,n)->new Overdue(r.getObject(1,UUID.class),r.getObject(2,UUID.class),r.getObject(3,LocalDate.class)),asOf); }
    public int markOverdue(UUID installment) { return jdbc.update("UPDATE loan_repayment_installments SET status='OVERDUE' WHERE installment_id=? AND status IN ('DUE','PARTIALLY_PAID')",installment); }
    public int insertDelinquency(UUID id, UUID application, UUID installment, LocalDate date, UUID actor, Instant at) { return jdbc.update("INSERT INTO loan_delinquency_events(delinquency_event_id,application_id,installment_id,event_date,event_type,created_by_user_id,created_at) VALUES (?,?,?,?,'OVERDUE',?,?) ON CONFLICT DO NOTHING",id,application,installment,date,actor,Timestamp.from(at)); }
    public record Disbursement(UUID id, UUID ledgerEntryId, BigDecimal amount) { }
    public record Installment(UUID id, UUID scheduleId, UUID applicationId, BigDecimal totalDue, BigDecimal principalDue, BigDecimal interestDue, String status, LocalDate dueDate) { }
    public record Payment(UUID id, UUID installmentId, UUID ledgerEntryId, BigDecimal amount, BigDecimal principal, BigDecimal interest, Instant paidAt, String status) { }
    public record Overdue(UUID installmentId, UUID applicationId, LocalDate dueDate) { }
}
