package com.example.platform.fee.application;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;

import com.example.platform.accounts.domain.CustomerAccountException;
import com.example.platform.accounts.product.domain.AccountProductStatus;
import com.example.platform.accounts.product.persistence.AccountProductRepository;
import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.fee.domain.FeeQuoteRecord;
import com.example.platform.fee.domain.FeeVersionRecord;
import com.example.platform.fee.persistence.FeeRepository;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.transactionengine.persistence.FinancialOperationRepository;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class FeeService {
    private static final int SCALE = 8;
    private final FeeRepository fees;
    private final AccountProductRepository products;
    private final AuditEventService auditEvents;
    private final FinancialOperationRepository operations;

    public FeeService(FeeRepository fees, AccountProductRepository products, AuditEventService auditEvents,
            FinancialOperationRepository operations) {
        this.fees = fees; this.products = products; this.auditEvents = auditEvents; this.operations = operations;
    }

    @Transactional
    public FeeVersionRecord createVersion(UUID productId, String currency, String channel, String type,
            BigDecimal fixed, BigDecimal rate, BigDecimal min, BigDecimal max, LocalDate from, LocalDate to) {
        UUID actor = requireActor("accounts:products:fees:update");
        var product = products.find(productId, true).orElseThrow(() -> conflict("ACCOUNT_PRODUCT_NOT_FOUND", "error.accounts.product_not_found"));
        if (product.status() != AccountProductStatus.DRAFT || !product.supportedCurrencies().contains(currency)) throw conflict("FEE_PRODUCT_INVALID", "error.fee.product_invalid");
        if ("FIXED".equals(type) ? fixed == null || rate != null : rate == null || fixed != null) throw bad("FEE_DEFINITION_INVALID", "error.fee.definition_invalid");
        if (from == null || (to != null && !to.isAfter(from)) || (min != null && max != null && max.compareTo(min)<0)) throw bad("FEE_PERIOD_INVALID", "error.fee.period_invalid");
        try {
            FeeVersionRecord result = fees.insertVersion(productId,currency,channel,type,fixed,rate,min,max,from,to,actor);
            auditEvents.record(AuditEventDraft.user(actor,"ACCOUNT_PRODUCT.FEE_VERSION_CREATED","ACCOUNTS",result.feeVersionId(),"FEE_VERSION",productId,productId,null,"CREATED",AuditOutcome.SUCCESS,"FEE_VERSION_CREATED","FEE_VERSION_CREATED"));
            return result;
        } catch (RuntimeException ex) { throw conflict("FEE_VERSION_CONFLICT", "error.fee.conflict"); }
    }

    @Transactional
    public FeeQuoteRecord quote(UUID operationId, UUID accountId, String currency, String channel, BigDecimal baseAmount) {
        UUID actor = requireActor("transaction:operations:fee:quote");
        if (baseAmount == null || baseAmount.signum() < 0) throw bad("FEE_AMOUNT_INVALID", "error.fee.amount_invalid");
        var operation = operations.findById(operationId, false).orElseThrow(() -> bad("FEE_OPERATION_INVALID", "error.fee.operation_invalid"));
        if (!operation.customerAccountId().equals(accountId) || !operation.currencyCode().equals(currency)
                || operation.amount().compareTo(baseAmount) != 0 || !operation.channelCode().equals(channel)) {
            throw bad("FEE_OPERATION_INVALID", "error.fee.operation_invalid");
        }
        List<FeeVersionRecord> candidates = fees.findApplicable(accountId,currency,channel,LocalDate.now(ZoneId.of("Africa/Cairo")));
        FeeVersionRecord rule = candidates.isEmpty() ? null : candidates.get(0);
        BigDecimal amount = BigDecimal.ZERO;
        if (rule != null && !fees.isExempt(accountId, rule.productId(), currency, channel,
                LocalDate.now(ZoneId.of("Africa/Cairo")))) {
            amount = "FIXED".equals(rule.feeType()) ? rule.fixedAmount() : baseAmount.multiply(rule.percentageRate());
            if (rule.minimumAmount() != null && amount.compareTo(rule.minimumAmount()) < 0) amount = rule.minimumAmount();
            if (rule.maximumAmount() != null && amount.compareTo(rule.maximumAmount()) > 0) amount = rule.maximumAmount();
        }
        FeeQuoteRecord q = new FeeQuoteRecord(UUID.randomUUID(),operationId,accountId,rule==null?null:rule.feeVersionId(),currency,baseAmount,amount.setScale(SCALE,RoundingMode.HALF_UP),"QUOTED",Instant.now(),actor);
        FeeQuoteRecord stored = fees.insertQuote(q).orElseThrow(() -> conflict("FEE_QUOTE_EXISTS", "error.fee.quote_exists"));
        auditEvents.record(AuditEventDraft.user(actor,"TRANSACTION_OPERATION.FEE_QUOTED","TRANSACTION_ENGINE",operationId,"FEE_QUOTE",accountId,stored.feeVersionId(),null,stored.feeAmount().toPlainString(),AuditOutcome.SUCCESS,"FEE_QUOTED","FEE_QUOTED"));
        return stored;
    }

    @Transactional
    public void createExemption(UUID accountId, UUID productId, String currency, String channel,
            LocalDate from, LocalDate to, String reason) {
        UUID actor = requireActor("accounts:fees:exemption");
        if (from == null || (to != null && !to.isAfter(from))) throw bad("FEE_PERIOD_INVALID", "error.fee.period_invalid");
        fees.insertExemption(accountId, productId, currency, channel, from, to, reason, actor);
        auditEvents.record(AuditEventDraft.user(actor,"ACCOUNT.FEE_EXEMPTION_CREATED","ACCOUNTS",accountId,"FEE_EXEMPTION",accountId,productId,null,"ACTIVE",AuditOutcome.SUCCESS,"FEE_EXEMPTION_CREATED","FEE_EXEMPTION_CREATED"));
    }

    private UUID requireActor(String authority) { Authentication a=SecurityContextHolder.getContext().getAuthentication(); if(a==null || !(a.getPrincipal() instanceof IdentityPrincipal p) || a.getAuthorities().stream().noneMatch(x->authority.equals(x.getAuthority()))) throw new AccessDeniedException("Forbidden"); return ((IdentityPrincipal)a.getPrincipal()).getUserId(); }
    private CustomerAccountException bad(String c,String k){return new CustomerAccountException(HttpStatus.BAD_REQUEST,c,k);} private CustomerAccountException conflict(String c,String k){return new CustomerAccountException(HttpStatus.CONFLICT,c,k);}
}
