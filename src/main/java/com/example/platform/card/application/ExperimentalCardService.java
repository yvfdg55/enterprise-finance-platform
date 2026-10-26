package com.example.platform.card.application;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.HexFormat;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.platform.accounts.domain.CustomerAccountRecord;
import com.example.platform.accounts.domain.CustomerAccountStatus;
import com.example.platform.accounts.persistence.CustomerAccountRepository;
import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.card.domain.ExperimentalCardException;
import com.example.platform.card.domain.ExperimentalCardRecord;
import com.example.platform.card.domain.ExperimentalCardStatus;
import com.example.platform.card.persistence.ExperimentalCardRepository;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.privacy.authorization.PrivacyAuthorizationPolicy;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ExperimentalCardService {
    private static final Pattern KEY = Pattern.compile("[A-Za-z0-9._:-]{8,128}");
    private static final Pattern REASON = Pattern.compile("[A-Z][A-Z0-9_.-]{0,63}");
    private final ExperimentalCardRepository cards;
    private final DigitalCardIssuer issuer;
    private final CustomerAccountRepository accounts;
    private final PrivacyAuthorizationPolicy privacy;
    private final AuditEventService audit;

    public ExperimentalCardService(ExperimentalCardRepository cards, DigitalCardIssuer issuer,
            CustomerAccountRepository accounts,
            PrivacyAuthorizationPolicy privacy, AuditEventService audit) {
        this.cards = cards;
        this.issuer = issuer;
        this.accounts = accounts;
        this.privacy = privacy;
        this.audit = audit;
    }

    @Transactional
    public ExperimentalCardRecord issue(IssueExperimentalCardCommand command) {
        IdentityPrincipal actor = requireActor("cards:issue:own", "cards:issue:any");
        requirePrivacy();
        if (command == null || command.customerAccountId() == null
                || !("DIGITAL".equals(command.cardType()) || "VIRTUAL".equals(command.cardType()))
                || command.currencyCode() == null || !command.currencyCode().matches("[A-Z]{3}")
                || command.idempotencyKey() == null || !KEY.matcher(command.idempotencyKey()).matches()) {
            throw error(HttpStatus.BAD_REQUEST, "CARD_REQUEST_INVALID", "error.card.request_invalid");
        }
        CustomerAccountRecord account = accounts.findAccount(command.customerAccountId(), true).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "CARD_ACCOUNT_NOT_FOUND", "error.card.account_not_found"));
        requireOwnerOrAny(actor, account, "cards:issue:any");
        if (account.status() != CustomerAccountStatus.ACTIVE) {
            throw error(HttpStatus.CONFLICT, "CARD_ACCOUNT_INACTIVE", "error.card.account_inactive");
        }
        if (!account.baseCurrency().equals(command.currencyCode())) {
            throw error(HttpStatus.CONFLICT, "CARD_CURRENCY_MISMATCH", "error.card.currency_mismatch");
        }
        String keyHash = sha256(command.idempotencyKey());
        String requestHash = sha256(command.customerAccountId() + "|" + command.cardType() + "|" + command.currencyCode());
        var existing = cards.findByIdempotencyHash(keyHash);
        if (existing.isPresent()) {
            if (!existing.get().requestHash().equals(requestHash)) {
                throw error(HttpStatus.CONFLICT, "CARD_IDEMPOTENCY_CONFLICT", "error.card.idempotency_conflict");
            }
            return existing.get();
        }
        Instant now = Instant.now();
        UUID cardId = UUID.randomUUID();
        DigitalCardIssuer.IssuedDigitalCard issued = issuer.issue(cardId, command.currencyCode());
        ExperimentalCardRecord card = new ExperimentalCardRecord(cardId, account.accountId(), account.ownerIdentityUserId(),
                "DIGITAL", issued.providerCode(), issued.cardReference(), issued.lastFour(), command.currencyCode(),
                ExperimentalCardStatus.ACTIVE, keyHash, requestHash, actor.getUserId(), now, now, null);
        if (cards.insert(card) != 1) {
            return cards.findByIdempotencyHash(keyHash).orElseThrow(() ->
                    error(HttpStatus.CONFLICT, "CARD_IDEMPOTENCY_CONFLICT", "error.card.idempotency_conflict"));
        }
        cards.insertLifecycleEvent(card.cardId(), null, ExperimentalCardStatus.ACTIVE, "CARD_ISSUED", actor.getUserId());
        audit.record(AuditEventDraft.user(actor.getUserId(), "CARD.ISSUED", "PAYMENT_CARD", card.cardId(),
                "PAYMENT_CARD", card.customerAccountId(), null, null, "ACTIVE", AuditOutcome.SUCCESS,
                "CARD_ISSUED", "CARD_ISSUED"));
        return card;
    }

    @Transactional(readOnly = true)
    public ExperimentalCardRecord get(UUID cardId) {
        IdentityPrincipal actor = requireActor("cards:read:own", "cards:read:any");
        requirePrivacy();
        ExperimentalCardRecord card = cards.findById(cardId, false).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "CARD_NOT_FOUND", "error.card.not_found"));
        requireOwnerOrAny(actor, card.ownerIdentityUserId(), "cards:read:any");
        return card;
    }

    @Transactional
    public ExperimentalCardRecord freeze(UUID cardId, String reasonCode) {
        return transition(cardId, ExperimentalCardStatus.ACTIVE, ExperimentalCardStatus.FROZEN, reasonCode,
                "cards:lifecycle:own", "cards:lifecycle:any", "CARD.FROZEN");
    }

    @Transactional
    public ExperimentalCardRecord unfreeze(UUID cardId, String reasonCode) {
        return transition(cardId, ExperimentalCardStatus.FROZEN, ExperimentalCardStatus.ACTIVE, reasonCode,
                "cards:lifecycle:own", "cards:lifecycle:any", "CARD.UNFROZEN");
    }

    @Transactional
    public ExperimentalCardRecord cancel(UUID cardId, String reasonCode) {
        return transition(cardId, ExperimentalCardStatus.ACTIVE, ExperimentalCardStatus.CANCELLED, reasonCode,
                "cards:lifecycle:own", "cards:lifecycle:any", "CARD.CANCELLED");
    }

    private ExperimentalCardRecord transition(UUID cardId, ExperimentalCardStatus from, ExperimentalCardStatus to,
            String reasonCode, String ownAuthority, String anyAuthority, String eventType) {
        IdentityPrincipal actor = requireActor(ownAuthority, anyAuthority);
        requirePrivacy();
        if (reasonCode == null || !REASON.matcher(reasonCode).matches()) {
            throw error(HttpStatus.BAD_REQUEST, "CARD_REASON_INVALID", "error.card.reason_invalid");
        }
        ExperimentalCardRecord card = cards.findById(cardId, true).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "CARD_NOT_FOUND", "error.card.not_found"));
        requireOwnerOrAny(actor, card.ownerIdentityUserId(), anyAuthority);
        if (card.status() != from) {
            throw error(HttpStatus.CONFLICT, "CARD_STATE_INVALID", "error.card.state_invalid");
        }
        Instant cancelledAt = to == ExperimentalCardStatus.CANCELLED ? Instant.now() : null;
        if (cards.updateStatus(cardId, from, to, cancelledAt) != 1) {
            throw error(HttpStatus.CONFLICT, "CARD_STATE_CONCURRENT", "error.card.state_concurrent");
        }
        cards.insertLifecycleEvent(cardId, from, to, reasonCode, actor.getUserId());
        audit.record(AuditEventDraft.user(actor.getUserId(), eventType, "PAYMENT_CARD", cardId,
                "PAYMENT_CARD", card.customerAccountId(), null, null, to.name(), AuditOutcome.SUCCESS,
                eventType.replace('.', '_'), eventType.replace('.', '_')));
        return cards.findById(cardId, false).orElseThrow(() ->
                error(HttpStatus.NOT_FOUND, "CARD_NOT_FOUND", "error.card.not_found"));
    }

    private void requirePrivacy() {
        if (!privacy.mayAccess(SecurityContextHolder.getContext().getAuthentication(), "PAYMENT_CARD")) {
            throw new AccessDeniedException("Payment card access requires the card privacy permission");
        }
    }

    private IdentityPrincipal requireActor(String... authorities) {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof IdentityPrincipal actor)
                || java.util.Arrays.stream(authorities).noneMatch(a -> has(authentication, a))) {
            throw new AccessDeniedException("The required payment-card authority is missing");
        }
        return actor;
    }

    private void requireOwnerOrAny(IdentityPrincipal actor, CustomerAccountRecord account, String anyAuthority) {
        if (!account.ownerIdentityUserId().equals(actor.getUserId()) && !hasCurrent(anyAuthority)) {
            throw new AccessDeniedException("The payment card is not owned by this identity");
        }
    }

    private void requireOwnerOrAny(IdentityPrincipal actor, UUID ownerId, String anyAuthority) {
        if (!ownerId.equals(actor.getUserId()) && !hasCurrent(anyAuthority)) {
            throw new AccessDeniedException("The payment card is not owned by this identity");
        }
    }

    private boolean hasCurrent(String authority) { return has(SecurityContextHolder.getContext().getAuthentication(), authority); }
    private boolean has(Authentication authentication, String authority) {
        return authentication != null && authentication.getAuthorities().stream()
                .anyMatch(granted -> authority.equals(granted.getAuthority()));
    }

    private String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is required", exception);
        }
    }

    private ExperimentalCardException error(HttpStatus status, String code, String key) {
        return new ExperimentalCardException(status, code, key);
    }
}
