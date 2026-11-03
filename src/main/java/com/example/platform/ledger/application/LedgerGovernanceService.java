package com.example.platform.ledger.application;

import java.util.UUID;
import java.util.regex.Pattern;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.ledger.domain.LedgerException;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class LedgerGovernanceService {

    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");
    private static final Pattern VERSION = Pattern.compile("[A-Z0-9][A-Z0-9._-]{0,63}");
    private final JdbcTemplate jdbc;
    private final AuditEventService auditEvents;

    public LedgerGovernanceService(JdbcTemplate jdbc, AuditEventService auditEvents) {
        this.jdbc = jdbc;
        this.auditEvents = auditEvents;
    }

    @Transactional
    public void proposeCurrency(String code, Integer numericCode, String nameEn, String nameAr,
            int fractionDigits, String sourceName, String sourceVersion) {
        UUID actor = LedgerAuthorization.require("ledger:currency:reference:propose");
        if (code == null || !CURRENCY.matcher(code).matches() || numericCode == null
                || numericCode < 1 || numericCode > 999 || nameEn == null || nameEn.isBlank()
                || nameAr == null || nameAr.isBlank() || fractionDigits < 0 || fractionDigits > 8
                || sourceName == null || sourceName.isBlank() || sourceVersion == null || sourceVersion.isBlank()) {
            throw error(HttpStatus.BAD_REQUEST, "LEDGER_CURRENCY_REFERENCE_INVALID",
                    "error.ledger.currency_reference_invalid");
        }
        try {
            jdbc.update("""
                    INSERT INTO ledger_currency_reference_catalog(
                        currency_code, numeric_code, currency_name_en, currency_name_ar, fraction_digits,
                        source_name, source_version, lifecycle_status, created_by_user_id)
                    VALUES (?, ?, ?, ?, ?, ?, ?, 'PROPOSED', ?)
                    """, code, numericCode, nameEn.trim(), nameAr.trim(), fractionDigits,
                    sourceName.trim(), sourceVersion.trim(), actor);
        } catch (org.springframework.dao.DuplicateKeyException exception) {
            throw error(HttpStatus.CONFLICT, "LEDGER_CURRENCY_REFERENCE_CONFLICT",
                    "error.ledger.currency_reference_conflict");
        }
        auditEvents.record(AuditEventDraft.user(actor, "LEDGER.CURRENCY_REFERENCE_PROPOSED", "LEDGER",
                UUID.nameUUIDFromBytes(code.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                "CURRENCY_REFERENCE", null, null, null, "PROPOSED", AuditOutcome.SUCCESS,
                "CURRENCY_REFERENCE_PROPOSED", "CURRENCY_REFERENCE_PROPOSED"));
    }

    @Transactional
    public void approveCurrency(String code) {
        UUID actor = LedgerAuthorization.require("ledger:currency:reference:approve");
        if (code == null || !CURRENCY.matcher(code).matches()) {
            throw error(HttpStatus.BAD_REQUEST, "LEDGER_CURRENCY_REFERENCE_INVALID",
                    "error.ledger.currency_reference_invalid");
        }
        int changed = jdbc.update("""
                UPDATE ledger_currency_reference_catalog
                SET lifecycle_status = 'APPROVED', approved_by_user_id = ?, approved_at = CURRENT_TIMESTAMP
                WHERE currency_code = ? AND lifecycle_status = 'PROPOSED'
                  AND created_by_user_id <> ?
                """, actor, code, actor);
        if (changed != 1) {
            throw error(HttpStatus.CONFLICT, "LEDGER_CURRENCY_REFERENCE_NOT_APPROVABLE",
                    "error.ledger.currency_reference_not_approvable");
        }
        auditEvents.record(AuditEventDraft.user(actor, "LEDGER.CURRENCY_REFERENCE_APPROVED", "LEDGER",
                UUID.nameUUIDFromBytes(code.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                "CURRENCY_REFERENCE", null, null, "PROPOSED", "APPROVED", AuditOutcome.SUCCESS,
                "CURRENCY_REFERENCE_APPROVED", "CURRENCY_REFERENCE_APPROVED"));
    }

    @Transactional
    public void proposeChartRelease(String versionCode, String sourceName, String sourceVersion) {
        UUID actor = LedgerAuthorization.require("ledger:chart:release:propose");
        if (versionCode == null || !VERSION.matcher(versionCode).matches()
                || sourceName == null || sourceName.isBlank() || sourceVersion == null || sourceVersion.isBlank()) {
            throw error(HttpStatus.BAD_REQUEST, "LEDGER_CHART_RELEASE_INVALID",
                    "error.ledger.chart_release_invalid");
        }
        try {
            jdbc.update("""
                    INSERT INTO ledger_chart_of_accounts_releases(
                        release_id, version_code, source_name, source_version, lifecycle_status, created_by_user_id)
                    VALUES (?, ?, ?, ?, 'PROPOSED', ?)
                    """, UUID.randomUUID(), versionCode, sourceName.trim(), sourceVersion.trim(), actor);
        } catch (org.springframework.dao.DuplicateKeyException exception) {
            throw error(HttpStatus.CONFLICT, "LEDGER_CHART_RELEASE_CONFLICT",
                    "error.ledger.chart_release_conflict");
        }
        auditEvents.record(AuditEventDraft.user(actor, "LEDGER.CHART_RELEASE_PROPOSED", "LEDGER",
                UUID.nameUUIDFromBytes(versionCode.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                "CHART_OF_ACCOUNTS_RELEASE", null, null, null, "PROPOSED", AuditOutcome.SUCCESS,
                "CHART_RELEASE_PROPOSED", "CHART_RELEASE_PROPOSED"));
    }

    @Transactional
    public void approveChartRelease(String versionCode) {
        UUID actor = LedgerAuthorization.require("ledger:chart:release:approve");
        if (versionCode == null || !VERSION.matcher(versionCode).matches()) {
            throw error(HttpStatus.BAD_REQUEST, "LEDGER_CHART_RELEASE_INVALID",
                    "error.ledger.chart_release_invalid");
        }
        int changed = jdbc.update("""
                UPDATE ledger_chart_of_accounts_releases
                SET lifecycle_status = 'APPROVED', approved_by_user_id = ?, approved_at = CURRENT_TIMESTAMP
                WHERE version_code = ? AND lifecycle_status = 'PROPOSED'
                  AND created_by_user_id <> ?
                """, actor, versionCode, actor);
        if (changed != 1) {
            throw error(HttpStatus.CONFLICT, "LEDGER_CHART_RELEASE_NOT_APPROVABLE",
                    "error.ledger.chart_release_not_approvable");
        }
        auditEvents.record(AuditEventDraft.user(actor, "LEDGER.CHART_RELEASE_APPROVED", "LEDGER",
                UUID.nameUUIDFromBytes(versionCode.getBytes(java.nio.charset.StandardCharsets.UTF_8)),
                "CHART_OF_ACCOUNTS_RELEASE", null, null, "PROPOSED", "APPROVED", AuditOutcome.SUCCESS,
                "CHART_RELEASE_APPROVED", "CHART_RELEASE_APPROVED"));
    }

    private LedgerException error(HttpStatus status, String code, String messageKey) {
        return new LedgerException(status, code, messageKey);
    }
}
