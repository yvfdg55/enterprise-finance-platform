package com.example.platform.loan.persistence;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import com.example.platform.loan.domain.LoanLifecycleRecords.Contract;
import com.example.platform.loan.domain.LoanLifecycleRecords.Installment;
import com.example.platform.loan.domain.LoanLifecycleRecords.Offer;
import com.example.platform.loan.domain.LoanLifecycleRecords.Product;
import com.example.platform.loan.domain.LoanLifecycleRecords.Repayment;
import com.example.platform.loan.domain.LoanLifecycleRecords.ScheduleLine;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class LoanLifecycleRepository {
    public record InstallmentSnapshot(UUID installmentId, java.math.BigDecimal principalPaid,
            java.math.BigDecimal interestPaid, String status) { }
    public record Reversal(UUID reversalId, UUID repaymentId, UUID contractId, UUID ledgerEntryId,
            String idempotencyKeyHash, String requestHash, UUID createdByUserId, Instant createdAt) { }
    public record DisbursementReversal(UUID reversalId, UUID contractId, UUID originalEntryId,
            UUID reversalEntryId, String idempotencyKeyHash, String requestHash,
            UUID createdByUserId, Instant createdAt) { }

    private final JdbcTemplate jdbc;
    public LoanLifecycleRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void lockKey(String namespace, String hash) {
        jdbc.queryForObject("SELECT 1 FROM (SELECT pg_advisory_xact_lock(hashtextextended(?, 0))) lock_result",
                Integer.class, namespace + ":" + hash);
    }

    public Optional<Product> findActiveProduct(String productCode) {
        return jdbc.query("""
                SELECT product_code, version_no, currency_code, minimum_principal, maximum_principal,
                       minimum_term_months, maximum_term_months, annual_rate, origination_fee_rate, active
                FROM loan_demo_products WHERE product_code = ? AND active = TRUE
                ORDER BY version_no DESC LIMIT 1
                """, (rs, row) -> new Product(rs.getString("product_code"), rs.getInt("version_no"),
                rs.getString("currency_code"), rs.getBigDecimal("minimum_principal"),
                rs.getBigDecimal("maximum_principal"), rs.getInt("minimum_term_months"),
                rs.getInt("maximum_term_months"), rs.getBigDecimal("annual_rate"),
                rs.getBigDecimal("origination_fee_rate"), rs.getBoolean("active")), productCode)
                .stream().findFirst();
    }

    public int insertOffer(Offer offer) {
        jdbc.update("""
                INSERT INTO loan_offers(offer_id, loan_application_id, owner_identity_user_id, product_code,
                    product_version, workflow_request_id, currency_code, principal_amount, annual_rate,
                    origination_fee_amount, net_disbursement_amount, term_months, monthly_payment,
                    total_interest, total_repayment, valid_until, idempotency_key_hash, request_hash,
                    created_by_user_id, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, offer.offerId(), offer.applicationId(), offer.ownerUserId(), offer.productCode(),
                offer.productVersion(), offer.approvalWorkflowId(), offer.currencyCode(), offer.principal(),
                offer.annualRate(), offer.feeAmount(), offer.netDisbursement(), offer.termMonths(),
                offer.monthlyPayment(), offer.totalInterest(), offer.totalRepayment(),
                Timestamp.from(offer.validUntil()), offer.idempotencyKeyHash(), offer.requestHash(),
                offer.createdByUserId(), Timestamp.from(offer.createdAt()));
        for (ScheduleLine line : offer.schedule()) {
            jdbc.update("INSERT INTO loan_offer_installments(offer_id, installment_no, due_date, principal_due, interest_due) "
                    + "VALUES (?, ?, ?, ?, ?)", offer.offerId(), line.installmentNo(), Date.valueOf(line.dueDate()),
                    line.principalDue(), line.interestDue());
        }
        return 1;
    }

    public Optional<Offer> findOffer(UUID offerId) {
        return jdbc.query("SELECT * FROM loan_offers WHERE offer_id = ?", this::mapOffer, offerId).stream().findFirst();
    }
    public Optional<Offer> findOfferByKeyHash(String hash) {
        return jdbc.query("SELECT * FROM loan_offers WHERE idempotency_key_hash = ?", this::mapOffer, hash).stream().findFirst();
    }

    public String workflowStatus(UUID workflowRequestId) {
        return jdbc.query("SELECT status FROM workflow_requests WHERE request_id = ?", rs ->
                rs.next() ? rs.getString(1) : "NOT_FOUND", workflowRequestId);
    }

    public int insertContract(Contract contract) {
        jdbc.update("""
                INSERT INTO loan_contracts(contract_id, offer_id, loan_application_id, owner_identity_user_id,
                    customer_account_id, currency_code, principal_amount, outstanding_principal, annual_rate,
                    origination_fee_amount, monthly_payment, term_months, status, acceptance_idempotency_key_hash,
                    acceptance_request_hash, accepted_by_user_id, accepted_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'SIGNED', ?, ?, ?, ?, ?)
                """, contract.contractId(), contract.offerId(), contract.applicationId(), contract.ownerUserId(),
                contract.customerAccountId(), contract.currencyCode(), contract.principal(),
                contract.outstandingPrincipal(), contract.annualRate(), contract.feeAmount(),
                contract.monthlyPayment(), contract.termMonths(), contract.acceptanceKeyHash(),
                contract.acceptanceRequestHash(), contract.acceptedByUserId(), Timestamp.from(contract.acceptedAt()),
                Timestamp.from(contract.acceptedAt()));
        return 1;
    }

    public int insertInstallments(UUID contractId, List<ScheduleLine> schedule) {
        int count = 0;
        for (ScheduleLine line : schedule) {
            count += jdbc.update("""
                    INSERT INTO loan_installments(installment_id, contract_id, installment_no, due_date,
                        principal_due, interest_due, status)
                    VALUES (?, ?, ?, ?, ?, ?, 'PENDING')
                    """, UUID.randomUUID(), contractId, line.installmentNo(), Date.valueOf(line.dueDate()),
                    line.principalDue(), line.interestDue());
        }
        return count;
    }

    public Optional<Contract> findContract(UUID contractId, boolean lock) {
        return jdbc.query("SELECT * FROM loan_contracts WHERE contract_id = ?" + (lock ? " FOR UPDATE" : ""),
                this::mapContract, contractId).stream().findFirst();
    }
    public Optional<Contract> findContractByOffer(UUID offerId, boolean lock) {
        return jdbc.query("SELECT * FROM loan_contracts WHERE offer_id = ?" + (lock ? " FOR UPDATE" : ""),
                this::mapContract, offerId).stream().findFirst();
    }
    public Optional<Contract> findContractByAcceptanceHash(String hash) {
        return jdbc.query("SELECT * FROM loan_contracts WHERE acceptance_idempotency_key_hash = ?",
                this::mapContract, hash).stream().findFirst();
    }

    public int markDisbursed(UUID contractId, UUID entryId, Instant at) {
        return jdbc.update("""
                UPDATE loan_contracts SET status = 'ACTIVE', outstanding_principal = principal_amount,
                    disbursement_ledger_entry_id = ?, disbursed_at = ?, updated_at = CURRENT_TIMESTAMP
                WHERE contract_id = ? AND status = 'SIGNED' AND disbursement_ledger_entry_id IS NULL
                """, entryId, Timestamp.from(at), contractId);
    }

    public List<Installment> findDueInstallments(UUID contractId, LocalDate asOf, boolean lock) {
        String sql = "SELECT * FROM loan_installments WHERE contract_id = ? AND due_date <= ? "
                + "AND status IN ('PENDING','PARTIAL','OVERDUE') ORDER BY due_date, installment_no"
                + (lock ? " FOR UPDATE" : "");
        return jdbc.query(sql, this::mapInstallment, contractId, Date.valueOf(asOf));
    }
    public List<Installment> findAllInstallments(UUID contractId, boolean lock) {
        return jdbc.query("SELECT * FROM loan_installments WHERE contract_id = ? ORDER BY installment_no"
                + (lock ? " FOR UPDATE" : ""), this::mapInstallment, contractId);
    }
    public int updateInstallment(Installment row) {
        return jdbc.update("UPDATE loan_installments SET principal_paid = ?, interest_paid = ?, status = ? "
                + "WHERE installment_id = ?", row.principalPaid(), row.interestPaid(), row.status(), row.installmentId());
    }
    public int cancelUnpaidInstallments(UUID contractId) {
        return jdbc.update("UPDATE loan_installments SET status = 'CANCELLED' WHERE contract_id = ? "
                + "AND status IN ('PENDING','PARTIAL','OVERDUE')", contractId);
    }
    public int updateContractAfterRepayment(UUID contractId, java.math.BigDecimal outstanding, boolean paid) {
        return jdbc.update("""
                UPDATE loan_contracts SET outstanding_principal = ?, status = ?, updated_at = CURRENT_TIMESTAMP
                WHERE contract_id = ? AND status = 'ACTIVE'
                """, outstanding, paid ? "PAID" : "ACTIVE", contractId);
    }
    public int restoreContractAfterReversal(UUID contractId, java.math.BigDecimal outstanding) {
        return jdbc.update("UPDATE loan_contracts SET outstanding_principal = ?, status = 'ACTIVE', "
                + "updated_at = CURRENT_TIMESTAMP WHERE contract_id = ? AND status IN ('ACTIVE','PAID')",
                outstanding, contractId);
    }
    public int cancelSignedContract(UUID contractId) {
        return jdbc.update("UPDATE loan_contracts SET status = 'CANCELLED', updated_at = CURRENT_TIMESTAMP "
                + "WHERE contract_id = ? AND status = 'SIGNED'", contractId);
    }

    public int insertRepayment(Repayment repayment) {
        return jdbc.update("""
                INSERT INTO loan_repayments(repayment_id, contract_id, customer_account_id, requested_amount,
                    principal_amount, interest_amount, early_payoff, ledger_entry_id, idempotency_key_hash,
                    request_hash, created_by_user_id, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, repayment.repaymentId(), repayment.contractId(), repayment.customerAccountId(),
                repayment.amount(), repayment.principalAmount(), repayment.interestAmount(), repayment.earlyPayoff(),
                repayment.ledgerEntryId(), repayment.idempotencyKeyHash(), repayment.requestHash(),
                repayment.createdByUserId(), Timestamp.from(repayment.createdAt()));
    }
    public Optional<Repayment> findRepaymentByKeyHash(String hash) {
        return jdbc.query("SELECT * FROM loan_repayments WHERE idempotency_key_hash = ?", this::mapRepayment, hash)
                .stream().findFirst();
    }
    public Optional<Repayment> findRepayment(UUID repaymentId) {
        return jdbc.query("SELECT * FROM loan_repayments WHERE repayment_id = ?", this::mapRepayment, repaymentId)
                .stream().findFirst();
    }
    public boolean hasLaterRepayment(UUID contractId, Instant at) {
        Boolean exists = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM loan_repayments WHERE contract_id = ? AND created_at > ?)",
                Boolean.class, contractId, Timestamp.from(at));
        return Boolean.TRUE.equals(exists);
    }
    public boolean isLatestRepayment(UUID contractId, UUID repaymentId) {
        UUID latest = jdbc.query("SELECT r.repayment_id FROM loan_repayments r "
                + "WHERE r.contract_id = ? AND NOT EXISTS (SELECT 1 FROM loan_repayment_reversals x "
                + "WHERE x.repayment_id = r.repayment_id) "
                + "ORDER BY r.created_at DESC, r.repayment_id DESC LIMIT 1", rs ->
                rs.next() ? rs.getObject(1, UUID.class) : null, contractId);
        return repaymentId.equals(latest);
    }
    public boolean hasAnyRepayment(UUID contractId) {
        Boolean exists = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM loan_repayments WHERE contract_id = ?)",
                Boolean.class, contractId);
        return Boolean.TRUE.equals(exists);
    }
    public boolean hasUnreversedRepayment(UUID contractId) {
        Boolean exists = jdbc.queryForObject("SELECT EXISTS(SELECT 1 FROM loan_repayments r "
                + "WHERE r.contract_id = ? AND NOT EXISTS (SELECT 1 FROM loan_repayment_reversals x "
                + "WHERE x.repayment_id = r.repayment_id))", Boolean.class, contractId);
        return Boolean.TRUE.equals(exists);
    }
    public Optional<DisbursementReversal> findDisbursementReversalByKeyHash(String hash) {
        return jdbc.query("SELECT * FROM loan_disbursement_reversals WHERE idempotency_key_hash = ?",
                (rs, row) -> mapDisbursementReversal(rs), hash).stream().findFirst();
    }
    public int insertDisbursementReversal(DisbursementReversal reversal) {
        return jdbc.update("""
                INSERT INTO loan_disbursement_reversals(reversal_id, contract_id, original_ledger_entry_id,
                    reversal_ledger_entry_id, idempotency_key_hash, request_hash, created_by_user_id, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, reversal.reversalId(), reversal.contractId(), reversal.originalEntryId(),
                reversal.reversalEntryId(), reversal.idempotencyKeyHash(), reversal.requestHash(),
                reversal.createdByUserId(), Timestamp.from(reversal.createdAt()));
    }
    public int markDisbursementReversed(UUID contractId) {
        return jdbc.update("UPDATE loan_contracts SET status = 'CANCELLED', outstanding_principal = 0, "
                + "updated_at = CURRENT_TIMESTAMP WHERE contract_id = ? AND status = 'ACTIVE'", contractId);
    }

    public void insertInstallmentSnapshots(UUID repaymentId, List<Installment> previousRows) {
        for (Installment row : previousRows) {
            jdbc.update("""
                    INSERT INTO loan_repayment_installment_snapshots(
                        repayment_id, installment_id, previous_principal_paid, previous_interest_paid, previous_status)
                    VALUES (?, ?, ?, ?, ?)
                    """, repaymentId, row.installmentId(), row.principalPaid(), row.interestPaid(), row.status());
        }
    }
    public List<InstallmentSnapshot> findInstallmentSnapshots(UUID repaymentId) {
        return jdbc.query("""
                SELECT installment_id, previous_principal_paid, previous_interest_paid, previous_status
                FROM loan_repayment_installment_snapshots WHERE repayment_id = ? ORDER BY installment_id
                """, (rs, row) -> new InstallmentSnapshot(rs.getObject("installment_id", UUID.class),
                rs.getBigDecimal("previous_principal_paid"), rs.getBigDecimal("previous_interest_paid"),
                rs.getString("previous_status")), repaymentId);
    }
    public int restoreInstallment(InstallmentSnapshot snapshot) {
        return jdbc.update("UPDATE loan_installments SET principal_paid = ?, interest_paid = ?, status = ? "
                + "WHERE installment_id = ?", snapshot.principalPaid(), snapshot.interestPaid(),
                snapshot.status(), snapshot.installmentId());
    }

    public Optional<Reversal> findReversalByKeyHash(String hash) {
        return jdbc.query("SELECT * FROM loan_repayment_reversals WHERE idempotency_key_hash = ?",
                (rs, row) -> mapReversal(rs), hash).stream().findFirst();
    }
    public Optional<Reversal> findReversalByRepayment(UUID repaymentId) {
        return jdbc.query("SELECT * FROM loan_repayment_reversals WHERE repayment_id = ?",
                (rs, row) -> mapReversal(rs), repaymentId).stream().findFirst();
    }
    public int insertReversal(Reversal reversal) {
        return jdbc.update("""
                INSERT INTO loan_repayment_reversals(reversal_id, repayment_id, contract_id, ledger_entry_id,
                    idempotency_key_hash, request_hash, created_by_user_id, created_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """, reversal.reversalId(), reversal.repaymentId(), reversal.contractId(), reversal.ledgerEntryId(),
                reversal.idempotencyKeyHash(), reversal.requestHash(), reversal.createdByUserId(), Timestamp.from(reversal.createdAt()));
    }

    private Offer mapOffer(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        UUID id = rs.getObject("offer_id", UUID.class);
        List<ScheduleLine> schedule = jdbc.query("""
                SELECT installment_no, due_date, principal_due, interest_due FROM loan_offer_installments
                WHERE offer_id = ? ORDER BY installment_no
                """, (result, index) -> new ScheduleLine(result.getInt("installment_no"),
                result.getDate("due_date").toLocalDate(), result.getBigDecimal("principal_due"),
                result.getBigDecimal("interest_due")), id);
        return new Offer(id, rs.getObject("loan_application_id", UUID.class),
                rs.getObject("owner_identity_user_id", UUID.class), rs.getString("product_code"),
                rs.getInt("product_version"), rs.getObject("workflow_request_id", UUID.class),
                rs.getString("currency_code"), rs.getBigDecimal("principal_amount"),
                rs.getBigDecimal("annual_rate"), rs.getBigDecimal("origination_fee_amount"),
                rs.getBigDecimal("net_disbursement_amount"), rs.getInt("term_months"),
                rs.getBigDecimal("monthly_payment"), rs.getBigDecimal("total_interest"),
                rs.getBigDecimal("total_repayment"), rs.getTimestamp("valid_until").toInstant(),
                rs.getString("idempotency_key_hash").trim(), rs.getString("request_hash").trim(),
                rs.getObject("created_by_user_id", UUID.class), rs.getTimestamp("created_at").toInstant(), schedule);
    }
    private Contract mapContract(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        Timestamp disbursed = rs.getTimestamp("disbursed_at");
        return new Contract(rs.getObject("contract_id", UUID.class), rs.getObject("offer_id", UUID.class),
                rs.getObject("loan_application_id", UUID.class), rs.getObject("owner_identity_user_id", UUID.class),
                rs.getObject("customer_account_id", UUID.class), rs.getString("currency_code"),
                rs.getBigDecimal("principal_amount"), rs.getBigDecimal("outstanding_principal"),
                rs.getBigDecimal("annual_rate"), rs.getBigDecimal("origination_fee_amount"),
                rs.getBigDecimal("monthly_payment"), rs.getInt("term_months"), rs.getString("status"),
                rs.getObject("disbursement_ledger_entry_id", UUID.class),
                rs.getString("acceptance_idempotency_key_hash").trim(),
                rs.getString("acceptance_request_hash").trim(),
                rs.getObject("accepted_by_user_id", UUID.class), rs.getTimestamp("accepted_at").toInstant(),
                disbursed == null ? null : disbursed.toInstant());
    }
    private Installment mapInstallment(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Installment(rs.getObject("installment_id", UUID.class), rs.getObject("contract_id", UUID.class),
                rs.getInt("installment_no"), rs.getDate("due_date").toLocalDate(),
                rs.getBigDecimal("principal_due"), rs.getBigDecimal("interest_due"),
                rs.getBigDecimal("principal_paid"), rs.getBigDecimal("interest_paid"), rs.getString("status"));
    }
    private Repayment mapRepayment(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Repayment(rs.getObject("repayment_id", UUID.class), rs.getObject("contract_id", UUID.class),
                rs.getObject("customer_account_id", UUID.class), rs.getBigDecimal("requested_amount"),
                rs.getBigDecimal("principal_amount"), rs.getBigDecimal("interest_amount"),
                rs.getBoolean("early_payoff"), rs.getObject("ledger_entry_id", UUID.class),
                rs.getString("idempotency_key_hash").trim(), rs.getString("request_hash").trim(),
                rs.getObject("created_by_user_id", UUID.class), rs.getTimestamp("created_at").toInstant());
    }
    private Reversal mapReversal(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Reversal(rs.getObject("reversal_id", UUID.class), rs.getObject("repayment_id", UUID.class),
                rs.getObject("contract_id", UUID.class), rs.getObject("ledger_entry_id", UUID.class),
                rs.getString("idempotency_key_hash").trim(), rs.getString("request_hash").trim(),
                rs.getObject("created_by_user_id", UUID.class), rs.getTimestamp("created_at").toInstant());
    }
    private DisbursementReversal mapDisbursementReversal(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new DisbursementReversal(rs.getObject("reversal_id", UUID.class),
                rs.getObject("contract_id", UUID.class), rs.getObject("original_ledger_entry_id", UUID.class),
                rs.getObject("reversal_ledger_entry_id", UUID.class), rs.getString("idempotency_key_hash").trim(),
                rs.getString("request_hash").trim(), rs.getObject("created_by_user_id", UUID.class),
                rs.getTimestamp("created_at").toInstant());
    }
}
