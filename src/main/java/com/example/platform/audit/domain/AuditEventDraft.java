package com.example.platform.audit.domain;

import java.util.UUID;
import java.util.regex.Pattern;

public record AuditEventDraft(
        String eventType,
        String source,
        AuditActorMode actorMode,
        UUID actorUserId,
        UUID operationId,
        String subjectType,
        UUID subjectId,
        UUID relatedSubjectId,
        String previousState,
        String newState,
        AuditOutcome outcome,
        String reasonCode,
        String resultCode,
        String correlationId) {

    private static final Pattern CODE = Pattern.compile("[A-Z][A-Z0-9_.-]{0,95}");
    private static final Pattern CORRELATION = Pattern.compile("[A-Za-z0-9_-]{1,64}");

    public AuditEventDraft {
        requireCode(eventType, "eventType");
        requireCode(source, "source");
        if (actorMode == null || outcome == null) {
            throw new IllegalArgumentException("Audit actor mode and outcome are required");
        }
        if (actorMode == AuditActorMode.USER && actorUserId == null) {
            throw new IllegalArgumentException("A user audit actor requires an internal user ID");
        }
        if (actorMode != AuditActorMode.USER && actorUserId != null) {
            throw new IllegalArgumentException("Only a user audit actor may contain a user ID");
        }
        if ((subjectId != null || relatedSubjectId != null) && subjectType == null) {
            throw new IllegalArgumentException("A subject type is required when subject IDs are present");
        }
        if (subjectType != null) {
            requireCode(subjectType, "subjectType");
        }
        if (previousState != null) {
            requireCode(previousState, "previousState");
        }
        if (newState != null) {
            requireCode(newState, "newState");
        }
        if (reasonCode != null) {
            requireCode(reasonCode, "reasonCode");
        }
        if (resultCode != null) {
            requireCode(resultCode, "resultCode");
        }
        if (correlationId != null && !CORRELATION.matcher(correlationId).matches()) {
            throw new IllegalArgumentException("Audit correlation ID has an invalid format");
        }
    }

    public static AuditEventDraft currentUser(
            String eventType, String source, UUID operationId, String subjectType,
            UUID subjectId, UUID relatedSubjectId, String previousState, String newState,
            AuditOutcome outcome, String reasonCode, String resultCode) {
        return new AuditEventDraft(eventType, source, AuditActorMode.CURRENT_USER, null, operationId,
                subjectType, subjectId, relatedSubjectId, previousState, newState,
                outcome, reasonCode, resultCode, null);
    }

    public static AuditEventDraft user(
            UUID actorUserId, String eventType, String source, UUID operationId, String subjectType,
            UUID subjectId, UUID relatedSubjectId, String previousState, String newState,
            AuditOutcome outcome, String reasonCode, String resultCode) {
        return new AuditEventDraft(eventType, source, AuditActorMode.USER, actorUserId, operationId,
                subjectType, subjectId, relatedSubjectId, previousState, newState,
                outcome, reasonCode, resultCode, null);
    }

    public static AuditEventDraft anonymous(
            String eventType, String source, String subjectType, UUID subjectId,
            AuditOutcome outcome, String reasonCode, String resultCode) {
        return new AuditEventDraft(eventType, source, AuditActorMode.ANONYMOUS, null, null,
                subjectType, subjectId, null, null, null, outcome, reasonCode, resultCode, null);
    }

    public static AuditEventDraft system(
            String eventType, String source, UUID operationId, String subjectType,
            UUID subjectId, UUID relatedSubjectId, String previousState, String newState,
            AuditOutcome outcome, String reasonCode, String resultCode, String correlationId) {
        return new AuditEventDraft(eventType, source, AuditActorMode.SYSTEM, null, operationId,
                subjectType, subjectId, relatedSubjectId, previousState, newState,
                outcome, reasonCode, resultCode, correlationId);
    }

    private static void requireCode(String value, String field) {
        if (value == null || !CODE.matcher(value).matches()) {
            throw new IllegalArgumentException("Audit " + field + " must be a bounded code, not free text");
        }
        if (value.matches("[0-9]{14}")) {
            throw new IllegalArgumentException("Audit codes must not contain a full national identifier");
        }
    }
}
