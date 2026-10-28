package com.example.platform.loan.application;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import com.example.platform.accounts.domain.CustomerAccountStatus;
import com.example.platform.accounts.persistence.CustomerAccountRepository;
import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.ledger.application.JournalDraft;
import com.example.platform.ledger.application.JournalLineDraft;
import com.example.platform.ledger.application.LedgerAccountPostingQueryService;
import com.example.platform.ledger.application.LedgerJournalService;
import com.example.platform.ledger.domain.LedgerLineSide;
import com.example.platform.loan.domain.LoanApplicationRecord;
import com.example.platform.loan.domain.LoanApplicationStatus;
import com.example.platform.loan.domain.LoanPaymentResult;
import com.example.platform.loan.domain.LoanRepaymentException;
import com.example.platform.loan.persistence.LoanApplicationRepository;
import com.example.platform.loan.persistence.LoanLifecycleRepository;
import com.example.platform.loan.persistence.LoanLifecycleRepository.Installment;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LoanLifecycleService {
    private final LoanApplicationRepository applications;
    private final LoanLifecycleRepository lifecycle;
    private final CustomerAccountRepository accounts;
    private final LedgerJournalService journals;
    private final LedgerAccountPostingQueryService ledger;
    private final AuditEventService audit;
    private final JdbcTemplate jdbc;
    public LoanLifecycleService(LoanApplicationRepository applications, LoanLifecycleRepository lifecycle,
            CustomerAccountRepository accounts, LedgerJournalService journals, LedgerAccountPostingQueryService ledger,
            AuditEventService audit, JdbcTemplate jdbc) {
        this.applications=applications; this.lifecycle=lifecycle; this.accounts=accounts; this.journals=journals;
        this.ledger=ledger; this.audit=audit; this.jdbc=jdbc;
    }

    @Transactional
    public UUID disburse(UUID applicationId) {
        IdentityPrincipal actor=requireActor("loans:disburse");
        LoanApplicationRecord app=requireApplication(applicationId);
        if (app.status()!=LoanApplicationStatus.APPROVED) throw error(HttpStatus.CONFLICT,"LOAN_NOT_APPROVED","error.loan.not_approved");
        if (lifecycle.findDisbursementForUpdate(applicationId).isPresent())
            return lifecycle.findDisbursementForUpdate(applicationId).orElseThrow().ledgerEntryId();
        var account=accounts.findAccount(app.disbursementAccountId(),true).orElseThrow(()->error(HttpStatus.NOT_FOUND,"LOAN_ACCOUNT_NOT_FOUND","error.loan.account_not_found"));
        if (account.status()!=CustomerAccountStatus.ACTIVE) throw error(HttpStatus.CONFLICT,"LOAN_ACCOUNT_NOT_ACTIVE","error.loan.account_not_active");
        if (!account.baseCurrency().equals(app.currencyCode())) throw error(HttpStatus.CONFLICT,"LOAN_CURRENCY_MISMATCH","error.loan.currency_mismatch");
        var mapping=loanAccounts(app);
        JournalDraft draft=new JournalDraft(app.currencyCode(),"CUSTOMER_ACCOUNT",account.accountId(),"LOAN_DISBURSEMENT",
                List.of(new JournalLineDraft(mapping.asset(),LedgerLineSide.DEBIT,app.requestedAmount(),"LOAN_PRINCIPAL_DISBURSED"),
                        new JournalLineDraft(account.ledgerControlAccountId(),LedgerLineSide.CREDIT,app.requestedAmount(),"LOAN_CUSTOMER_CREDIT")));
        var entry=journals.createAndPostInternal(draft,"loan-disbursement:"+applicationId,actor.getUserId());
        lifecycle.insertDisbursement(UUID.randomUUID(),applicationId,account.accountId(),mapping.asset(),entry.entryId(),app.currencyCode(),app.requestedAmount(),actor.getUserId(),Instant.now());
        audit.record(AuditEventDraft.user(actor.getUserId(),"LOAN.DISBURSED","LOANS",applicationId,"LOAN_APPLICATION",app.customerProfileId(),entry.entryId(),"APPROVED","DISBURSED",AuditOutcome.SUCCESS,"LOAN_DISBURSEMENT","LOAN_DISBURSED"));
        return entry.entryId();
    }

    @Transactional
    public LoanPaymentResult collect(UUID installmentId, BigDecimal requestedAmount, String idempotencyKey) {
        IdentityPrincipal actor=requireActor("loans:collect");
        if (requestedAmount==null || requestedAmount.signum()<=0 || idempotencyKey==null || idempotencyKey.length()<8)
            throw error(HttpStatus.BAD_REQUEST,"LOAN_PAYMENT_INVALID","error.loan.payment_invalid");
        String key=hash(idempotencyKey);
        var previous=lifecycle.findPaymentByKey(key);
        if (previous.isPresent()) return new LoanPaymentResult(previous.get().id(),previous.get().installmentId(),previous.get().ledgerEntryId(),previous.get().amount(),previous.get().principal(),previous.get().interest(),previous.get().status(),previous.get().paidAt());
        Installment installment=lifecycle.findInstallmentForUpdate(installmentId).orElseThrow(()->error(HttpStatus.NOT_FOUND,"LOAN_INSTALLMENT_NOT_FOUND","error.loan.installment_not_found"));
        LoanApplicationRecord app=requireApplication(installment.applicationId());
        if (app.status()!=LoanApplicationStatus.APPROVED) throw error(HttpStatus.CONFLICT,"LOAN_NOT_APPROVED","error.loan.not_approved");
        var disbursement=lifecycle.findDisbursementForUpdate(app.applicationId()).orElseThrow(()->error(HttpStatus.CONFLICT,"LOAN_NOT_DISBURSED","error.loan.not_disbursed"));
        var account=accounts.findAccount(app.disbursementAccountId(),true).orElseThrow(()->error(HttpStatus.NOT_FOUND,"LOAN_ACCOUNT_NOT_FOUND","error.loan.account_not_found"));
        if (account.status()!=CustomerAccountStatus.ACTIVE) throw error(HttpStatus.CONFLICT,"LOAN_ACCOUNT_NOT_ACTIVE","error.loan.account_not_active");
        BigDecimal bookBalance = ledger.customerAccountSubledgerBalance(account.accountId(),app.currencyCode());
        BigDecimal activeHolds = jdbc.queryForObject("SELECT COALESCE(SUM(amount),0) FROM customer_account_balance_reservations WHERE account_id=? AND status='ACTIVE' AND (expires_at IS NULL OR expires_at > CURRENT_TIMESTAMP)", BigDecimal.class, account.accountId());
        BigDecimal available = bookBalance.subtract(activeHolds == null ? BigDecimal.ZERO : activeHolds);
        if (available.compareTo(requestedAmount)<0)
            throw error(HttpStatus.CONFLICT,"LOAN_INSUFFICIENT_FUNDS","error.loan.insufficient_funds");
        BigDecimal paid=lifecycle.paidAmount(installmentId), remaining=installment.totalDue().subtract(paid);
        if (requestedAmount.compareTo(remaining)>0) throw error(HttpStatus.UNPROCESSABLE_ENTITY,"LOAN_PAYMENT_EXCEEDS_DUE","error.loan.payment_exceeds_due");
        BigDecimal interest=requestedAmount.min(installment.interestDue().subtract(paid.min(installment.interestDue()))).max(BigDecimal.ZERO);
        BigDecimal principal=requestedAmount.subtract(interest);
        var mapping=loanAccounts(app);
        if (interest.signum()>0 && mapping.income()==null) throw error(HttpStatus.CONFLICT,"LOAN_INTEREST_ACCOUNT_NOT_CONFIGURED","error.loan.interest_account_not_configured");
        var lines=new java.util.ArrayList<JournalLineDraft>();
        lines.add(new JournalLineDraft(account.ledgerControlAccountId(),LedgerLineSide.DEBIT,requestedAmount,"LOAN_INSTALLMENT_COLLECTION"));
        lines.add(new JournalLineDraft(mapping.asset(),LedgerLineSide.CREDIT,principal,"LOAN_PRINCIPAL_COLLECTION"));
        if (interest.signum()>0) lines.add(new JournalLineDraft(mapping.income(),LedgerLineSide.CREDIT,interest,"LOAN_INTEREST_INCOME"));
        var entry=journals.createAndPostInternal(new JournalDraft(app.currencyCode(),"CUSTOMER_ACCOUNT",account.accountId(),"LOAN_INSTALLMENT_COLLECTION",lines),"loan-payment:"+key,actor.getUserId());
        UUID paymentId=UUID.randomUUID(); lifecycle.insertPayment(paymentId,app.applicationId(),installmentId,account.accountId(),entry.entryId(),key,app.currencyCode(),requestedAmount,principal,interest,Instant.now());
        BigDecimal after=paid.add(requestedAmount); String status=after.compareTo(installment.totalDue())==0?"PAID":"PARTIALLY_PAID";
        lifecycle.updateInstallment(installmentId,status,status.equals("PAID")?Instant.now():null);
        audit.record(AuditEventDraft.user(actor.getUserId(),"LOAN.INSTALLMENT_COLLECTED","LOANS",installmentId,"LOAN_INSTALLMENT",app.customerProfileId(),entry.entryId(),installment.status(),status,AuditOutcome.SUCCESS,"LOAN_COLLECTION","LOAN_INSTALLMENT_COLLECTED"));
        return new LoanPaymentResult(paymentId,installmentId,entry.entryId(),requestedAmount,principal,interest,status,Instant.now());
    }

    @Transactional
    public int markOverdue(LocalDate asOf) {
        IdentityPrincipal actor=requireActor("loans:delinquency:manage");
        int count=0; for(var row:lifecycle.findDueOverdue(asOf)) { if(lifecycle.markOverdue(row.installmentId())==1) { lifecycle.insertDelinquency(UUID.randomUUID(),row.applicationId(),row.installmentId(),asOf,actor.getUserId(),Instant.now()); count++; } }
        return count;
    }
    private LoanApplicationRecord requireApplication(UUID id) { return applications.findById(id).orElseThrow(()->error(HttpStatus.NOT_FOUND,"LOAN_APPLICATION_NOT_FOUND","error.loan.not_found")); }
    private Mapping loanAccounts(LoanApplicationRecord app) { var ids=jdbc.query("SELECT loan_asset_account_id,interest_income_account_id FROM loan_ledger_account_mappings WHERE product_code=? AND currency_code=?",(r,n)->new Mapping(r.getObject(1,UUID.class),r.getObject(2,UUID.class)),app.productCode(),app.currencyCode()).stream().findFirst().orElseThrow(()->error(HttpStatus.CONFLICT,"LOAN_LEDGER_MAPPING_NOT_FOUND","error.loan.ledger_mapping_not_found")); return ids; }
    private IdentityPrincipal requireActor(String authority) { Authentication a=SecurityContextHolder.getContext().getAuthentication(); if(a==null||!(a.getPrincipal() instanceof IdentityPrincipal p)||a.getAuthorities().stream().noneMatch(x->authority.equals(x.getAuthority()))) throw new AccessDeniedException("The required loan authority is missing"); return (IdentityPrincipal)a.getPrincipal(); }
    private LoanRepaymentException error(HttpStatus status,String code,String key){return new LoanRepaymentException(status,code,key);}
    private String hash(String value){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));}catch(NoSuchAlgorithmException e){throw new IllegalStateException(e);}}
    private record Mapping(UUID asset, UUID income) { }
}
