package com.example.platform.kyc.application;

import java.io.IOException;
import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.customer.persistence.CustomerProfileRepository;
import com.example.platform.identity.authentication.IdentityPrincipal;
import com.example.platform.kyc.api.KycCaseResponse;
import com.example.platform.kyc.api.KycDocumentContent;
import com.example.platform.kyc.api.KycDocumentResponse;
import com.example.platform.kyc.api.KycReviewResponse;
import com.example.platform.kyc.domain.KycCaseRecord;
import com.example.platform.kyc.domain.KycCaseStatus;
import com.example.platform.kyc.domain.KycDocumentDecision;
import com.example.platform.kyc.domain.KycDocumentRecord;
import com.example.platform.kyc.domain.KycDocumentRequestRecord;
import com.example.platform.kyc.domain.KycDocumentStatus;
import com.example.platform.kyc.domain.KycDocumentTypeRecord;
import com.example.platform.kyc.domain.KycException;
import com.example.platform.kyc.domain.KycReviewReason;
import com.example.platform.kyc.domain.KycReviewRecord;
import com.example.platform.kyc.persistence.KycRepository;
import com.example.platform.kyc.provider.DocumentExtractionProvider;
import com.example.platform.kyc.provider.DocumentExtractionResult;
import com.example.platform.kyc.provider.IdentityVerificationProvider;
import com.example.platform.kyc.provider.IdentityVerificationResult;
import com.example.platform.kyc.provider.MalwareScanVerdict;
import com.example.platform.kyc.provider.MalwareScannerProvider;
import com.example.platform.kyc.storage.DocumentSignatureDetector;
import com.example.platform.kyc.storage.EncryptedDocumentStorage;
import com.example.platform.kyc.storage.KycDataCipher;
import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.web.multipart.MultipartFile;

@Service
public class KycService {

    private static final Pattern PROVIDER_CODE = Pattern.compile("[A-Z0-9_]{1,64}");
    private static final TypeReference<Map<String, String>> STRING_MAP = new TypeReference<>() { };
    private final KycRepository repository;
    private final AuditEventService auditEvents;
    private final CustomerProfileRepository customerProfiles;
    private final EncryptedDocumentStorage storage;
    private final KycDataCipher dataCipher;
    private final MalwareScannerProvider malwareScanner;
    private final DocumentExtractionProvider extractionProvider;
    private final IdentityVerificationProvider identityVerificationProvider;
    private final KycRuleEngine ruleEngine;
    private final ObjectMapper objectMapper;
    private final DocumentSignatureDetector signatureDetector = new DocumentSignatureDetector();

    public KycService(
            KycRepository repository,
            AuditEventService auditEvents,
            CustomerProfileRepository customerProfiles,
            EncryptedDocumentStorage storage,
            KycDataCipher dataCipher,
            MalwareScannerProvider malwareScanner,
            DocumentExtractionProvider extractionProvider,
            IdentityVerificationProvider identityVerificationProvider,
            KycRuleEngine ruleEngine,
            ObjectMapper objectMapper) {
        this.repository = repository;
        this.auditEvents = auditEvents;
        this.customerProfiles = customerProfiles;
        this.storage = storage;
        this.dataCipher = dataCipher;
        this.malwareScanner = malwareScanner;
        this.extractionProvider = extractionProvider;
        this.identityVerificationProvider = identityVerificationProvider;
        this.ruleEngine = ruleEngine;
        this.objectMapper = objectMapper;
    }

    @Transactional
    @PreAuthorize("@kycAuthorizationPolicy.canCreateCase(authentication, #customerProfileId)")
    public KycCaseResponse createCase(UUID customerProfileId) {
        UUID actor = actorId();
        if (!customerProfiles.existsByIdAndIdentityUser_Id(customerProfileId, actor)) {
            throw notFound();
        }
        KycCaseRecord kycCase = repository.createCase(customerProfileId, actor);
        audit(kycCase.id(), null, actor, "CASE_CREATED", null, KycCaseStatus.DRAFT.name(), null);
        return view(kycCase);
    }

    @Transactional(readOnly = true)
    @PreAuthorize("@kycAuthorizationPolicy.canReadCase(authentication, #caseId)")
    public KycCaseResponse getCase(UUID caseId) {
        return view(requireCase(caseId));
    }

    @Transactional
    @PreAuthorize("@kycAuthorizationPolicy.canUpload(authentication, #caseId)")
    public KycDocumentResponse uploadDocument(UUID caseId, String documentTypeCode, MultipartFile file) {
        UUID actor = actorId();
        KycCaseRecord kycCase = repository.lockCase(caseId).orElseThrow(KycService::notFound);
        if (kycCase.status() != KycCaseStatus.DRAFT && kycCase.status() != KycCaseStatus.NEEDS_RESUBMISSION) {
            throw conflict("KYC_CASE_UPLOAD_NOT_ALLOWED", "error.kyc.case_upload_not_allowed");
        }
        KycDocumentTypeRecord type = requireDocumentType(documentTypeCode);
        if (!type.supports(kycCase.customerType())) {
            throw badRequest("KYC_DOCUMENT_TYPE_NOT_APPLICABLE", "error.kyc.document_type_not_applicable");
        }
        if (file == null || file.isEmpty()) {
            throw badRequest("KYC_FILE_EMPTY", "error.kyc.file_empty");
        }
        if (file.getSize() > type.maxFileSizeBytes()) {
            throw new KycException(HttpStatus.PAYLOAD_TOO_LARGE, "KYC_FILE_TOO_LARGE", "error.kyc.file_too_large");
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException exception) {
            throw badRequest("KYC_FILE_READ_FAILED", "error.kyc.file_invalid");
        }
        if (bytes.length == 0 || bytes.length > type.maxFileSizeBytes()) {
            throw new KycException(HttpStatus.PAYLOAD_TOO_LARGE, "KYC_FILE_TOO_LARGE", "error.kyc.file_too_large");
        }
        String mimeType = signatureDetector.detect(bytes);
        if (mimeType == null || !type.allowedMimeTypes().contains(mimeType)) {
            throw badRequest("KYC_FILE_SIGNATURE_INVALID", "error.kyc.file_signature_invalid");
        }

        String storageKey = storage.store(bytes);
        UUID documentId = UUID.randomUUID();
        try {
            registerRollbackCleanup(storageKey);
            int version = repository.nextDocumentVersion(caseId, type.code());
            KycDocumentRecord document = repository.insertDocument(documentId, caseId, type.code(), version,
                    storageKey, mimeType, bytes.length, sha256(bytes), actor);
            repository.fulfillOpenRequests(caseId, type.code());
            audit(caseId, documentId, actor, "DOCUMENT_UPLOADED", null,
                    KycDocumentStatus.UPLOADED.name(), null);
            return KycDocumentResponse.from(document);
        } catch (RuntimeException exception) {
            if (!TransactionSynchronizationManager.isSynchronizationActive()) {
                storage.delete(storageKey);
            }
            throw exception;
        }
    }

    @Transactional
    @PreAuthorize("@kycAuthorizationPolicy.canSubmitCase(authentication, #caseId)")
    public KycCaseResponse submitCase(UUID caseId) {
        UUID actor = actorId();
        KycCaseRecord current = repository.lockCase(caseId).orElseThrow(KycService::notFound);
        if (!current.status().canTransitionTo(KycCaseStatus.SUBMITTED)) {
            throw conflict("KYC_CASE_TRANSITION_INVALID", "error.kyc.case_transition_invalid");
        }
        Map<String, KycDocumentRecord> latest = latestDocuments(repository.listDocuments(caseId));
        if (latest.isEmpty() || latest.values().stream().anyMatch(document ->
                document.status() != KycDocumentStatus.PENDING_REVIEW
                        && document.status() != KycDocumentStatus.VERIFIED)) {
            throw conflict("KYC_CASE_DOCUMENTS_NOT_READY", "error.kyc.documents_not_ready");
        }
        if (repository.hasOpenDocumentRequests(caseId)) {
            throw conflict("KYC_CASE_DOCUMENTS_REQUESTED", "error.kyc.additional_documents_required");
        }
        repository.updateCaseStatus(caseId, KycCaseStatus.SUBMITTED);
        audit(caseId, null, actor, "CASE_SUBMITTED", current.status().name(), KycCaseStatus.SUBMITTED.name(), null);
        return view(repository.findCase(caseId).orElseThrow());
    }

    @Transactional
    @PreAuthorize("@kycAuthorizationPolicy.canProcess(authentication, #documentId)")
    public KycDocumentResponse processDocument(UUID documentId) {
        UUID actor = actorId();
        KycDocumentRecord found = repository.findDocument(documentId).orElseThrow(KycService::notFound);
        KycCaseRecord kycCase = repository.lockCase(found.caseId()).orElseThrow(KycService::notFound);
        KycDocumentRecord document = repository.lockDocument(documentId).orElseThrow(KycService::notFound);
        if (document.status() == KycDocumentStatus.UPLOADED) {
            requireTransition(document.status(), KycDocumentStatus.PROCESSING);
            repository.updateDocumentStatus(documentId, KycDocumentStatus.PROCESSING);
            audit(kycCase.id(), documentId, actor, "DOCUMENT_PROCESSING_STARTED",
                    document.status().name(), KycDocumentStatus.PROCESSING.name(), null);
        } else if (document.status() != KycDocumentStatus.PROCESSING) {
            throw conflict("KYC_DOCUMENT_TRANSITION_INVALID", "error.kyc.document_transition_invalid");
        }

        byte[] bytes = storage.read(document.storageKey());
        MalwareScanVerdict scanVerdict;
        try {
            scanVerdict = malwareScanner.scan(bytes);
        } catch (RuntimeException exception) {
            scanVerdict = MalwareScanVerdict.UNAVAILABLE;
        }
        if (scanVerdict == null || scanVerdict == MalwareScanVerdict.UNAVAILABLE) {
            audit(kycCase.id(), documentId, actor, "MALWARE_SCAN_UNAVAILABLE",
                    KycDocumentStatus.PROCESSING.name(), KycDocumentStatus.PROCESSING.name(), null);
            return KycDocumentResponse.from(repository.findDocument(documentId).orElseThrow());
        }
        if (scanVerdict == MalwareScanVerdict.MALICIOUS) {
            requireTransition(KycDocumentStatus.PROCESSING, KycDocumentStatus.NEEDS_RESUBMISSION);
            repository.updateDocumentStatus(documentId, KycDocumentStatus.NEEDS_RESUBMISSION);
            markCaseForResubmission(kycCase, actor, documentId, "MALWARE_DETECTED");
            audit(kycCase.id(), documentId, actor, "MALWARE_DETECTED",
                    KycDocumentStatus.PROCESSING.name(), KycDocumentStatus.NEEDS_RESUBMISSION.name(), null);
            return KycDocumentResponse.from(repository.findDocument(documentId).orElseThrow());
        }

        KycDocumentTypeRecord type = requireDocumentType(document.documentTypeCode());
        DocumentExtractionResult raw;
        try {
            raw = extractionProvider.extract(document.documentTypeCode(), document.detectedMimeType(), bytes);
        } catch (RuntimeException exception) {
            raw = new DocumentExtractionResult("PROVIDER_FAILED",
                    DocumentExtractionResult.Status.FAILED, Map.of(), null);
        }
        if (raw == null) {
            raw = new DocumentExtractionResult("PROVIDER_FAILED", DocumentExtractionResult.Status.FAILED, Map.of(), null);
        }
        String providerCode = safeProviderCode(raw.providerCode());
        Map<String, String> safeFields = filterExtractedFields(type, raw.fields());
        DocumentExtractionResult extraction = new DocumentExtractionResult(providerCode,
                raw.status(), safeFields, validConfidence(raw.confidence()) ? raw.confidence() : null);
        List<Map<String, String>> previousFields = readPreviousFields(caseIdOf(document));
        byte[] encryptedFields = safeFields.isEmpty() ? null : dataCipher.encrypt(writeFields(safeFields));
        repository.insertExtractionResult(UUID.randomUUID(), documentId, providerCode,
                extraction.status().name(), encryptedFields, extraction.confidence());
        for (KycRuleEngine.RuleResult result : ruleEngine.evaluate(type, extraction, previousFields)) {
            repository.insertRuleResult(UUID.randomUUID(), documentId, result.code(),
                    result.result().name(), providerCode);
        }
        requireTransition(KycDocumentStatus.PROCESSING, KycDocumentStatus.PENDING_REVIEW);
        repository.updateDocumentStatus(documentId, KycDocumentStatus.PENDING_REVIEW);
        audit(kycCase.id(), documentId, actor, "EXTRACTION_RECORDED",
                KycDocumentStatus.PROCESSING.name(), KycDocumentStatus.PENDING_REVIEW.name(), providerCode);
        return KycDocumentResponse.from(repository.findDocument(documentId).orElseThrow());
    }

    @Transactional(readOnly = true)
    @PreAuthorize("@kycAuthorizationPolicy.canReadReviewQueue(authentication)")
    public List<KycDocumentResponse> pendingReviewQueue() {
        return repository.pendingReviewDocuments().stream().map(KycDocumentResponse::from).toList();
    }

    @Transactional
    @PreAuthorize("@kycAuthorizationPolicy.canReview(authentication, #documentId)")
    public KycReviewResponse recommendDocumentDecision(UUID documentId, KycDocumentDecision decision,
            KycReviewReason reason) {
        UUID reviewerId = actorId();
        KycDocumentRecord found = repository.findDocument(documentId).orElseThrow(KycService::notFound);
        KycCaseRecord kycCase = repository.lockCase(found.caseId()).orElseThrow(KycService::notFound);
        KycDocumentRecord document = repository.lockDocument(documentId).orElseThrow(KycService::notFound);
        if (kycCase.status() != KycCaseStatus.SUBMITTED || document.status() != KycDocumentStatus.PENDING_REVIEW
                || !repository.isLatestDocument(document)) {
            throw conflict("KYC_DOCUMENT_TRANSITION_INVALID", "error.kyc.document_transition_invalid");
        }
        if (repository.hasPendingReview(documentId)) {
            throw conflict("KYC_REVIEW_ALREADY_PENDING", "error.kyc.review_pending");
        }
        if (decision == KycDocumentDecision.VERIFIED && repository.hasFailedRule(documentId)) {
            throw conflict("KYC_DOCUMENT_RULES_FAILED", "error.kyc.document_rules_failed");
        }
        UUID reviewId = UUID.randomUUID();
        KycReviewRecord review = repository.createReview(reviewId, documentId, kycCase.applicantUserId(),
                reviewerId, decision, reason);
        audit(kycCase.id(), documentId, reviewerId, "REVIEW_RECOMMENDED",
                document.status().name(), document.status().name(), reason.name());
        return KycReviewResponse.from(review);
    }

    @Transactional
    @PreAuthorize("@kycAuthorizationPolicy.canApprove(authentication, #reviewId)")
    public KycReviewResponse decideReview(UUID reviewId, boolean approve) {
        UUID approverId = actorId();
        KycReviewRecord review = repository.lockReview(reviewId).orElseThrow(KycService::notFound);
        UUID caseId = repository.reviewCaseId(reviewId);
        KycCaseRecord kycCase = repository.lockCase(caseId).orElseThrow(KycService::notFound);
        KycDocumentRecord document = repository.lockDocument(review.documentId()).orElseThrow(KycService::notFound);
        if (review.approvalStatus() != KycReviewRecord.ApprovalStatus.PENDING
                || approverId.equals(review.applicantUserId()) || approverId.equals(review.reviewerUserId())
                || !kycCase.applicantUserId().equals(review.applicantUserId())) {
            throw conflict("KYC_REVIEW_DECISION_INVALID", "error.kyc.review_decision_invalid");
        }
        if (!approve) {
            repository.decideReview(reviewId, KycReviewRecord.ApprovalStatus.DECLINED, approverId);
            audit(caseId, document.id(), approverId, "REVIEW_DECLINED",
                    document.status().name(), document.status().name(), review.reason().name());
            return KycReviewResponse.from(repository.findReview(reviewId).orElseThrow());
        }
        if (document.status() != KycDocumentStatus.PENDING_REVIEW || !repository.isLatestDocument(document)) {
            throw conflict("KYC_DOCUMENT_TRANSITION_INVALID", "error.kyc.document_transition_invalid");
        }
        KycDocumentStatus nextDocumentStatus = KycDocumentStatus.valueOf(review.recommendation().name());
        requireTransition(document.status(), nextDocumentStatus);
        repository.decideReview(reviewId, KycReviewRecord.ApprovalStatus.APPROVED, approverId);
        repository.updateDocumentStatus(document.id(), nextDocumentStatus);
        String reason = review.reason().name();
        if (nextDocumentStatus == KycDocumentStatus.REJECTED
                || nextDocumentStatus == KycDocumentStatus.NEEDS_RESUBMISSION) {
            markCaseForResubmission(kycCase, approverId, document.id(), reason);
        } else if (nextDocumentStatus == KycDocumentStatus.VERIFIED
                && repository.allLatestDocumentsVerified(caseId) && !repository.hasOpenDocumentRequests(caseId)) {
            if (kycCase.status().canTransitionTo(KycCaseStatus.APPROVED)) {
                repository.updateCaseStatus(caseId, KycCaseStatus.APPROVED);
            }
        }
        audit(caseId, document.id(), approverId, "REVIEW_APPROVED",
                document.status().name(), nextDocumentStatus.name(), reason);
        return KycReviewResponse.from(repository.findReview(reviewId).orElseThrow());
    }

    @Transactional
    @PreAuthorize("@kycAuthorizationPolicy.canRequestDocument(authentication, #caseId)")
    public KycDocumentRequestRecord requestAdditionalDocument(UUID caseId, String typeCode, KycReviewReason reason) {
        UUID actor = actorId();
        KycCaseRecord current = repository.lockCase(caseId).orElseThrow(KycService::notFound);
        if (current.status() != KycCaseStatus.SUBMITTED && current.status() != KycCaseStatus.NEEDS_RESUBMISSION
                && current.status() != KycCaseStatus.APPROVED) {
            throw conflict("KYC_CASE_TRANSITION_INVALID", "error.kyc.case_transition_invalid");
        }
        KycDocumentTypeRecord type = requireDocumentType(typeCode);
        if (!type.supports(current.customerType())) {
            throw badRequest("KYC_DOCUMENT_TYPE_NOT_APPLICABLE", "error.kyc.document_type_not_applicable");
        }
        KycDocumentRequestRecord request = repository.createDocumentRequest(UUID.randomUUID(), caseId,
                type.code(), actor, reason.name());
        if (current.status() != KycCaseStatus.NEEDS_RESUBMISSION) {
            transitionCase(current, KycCaseStatus.NEEDS_RESUBMISSION);
            repository.updateCaseStatus(caseId, KycCaseStatus.NEEDS_RESUBMISSION);
        }
        audit(caseId, null, actor, "DOCUMENT_REQUESTED", current.status().name(),
                KycCaseStatus.NEEDS_RESUBMISSION.name(), reason.name());
        return request;
    }

    @Transactional
    @PreAuthorize("@kycAuthorizationPolicy.canTriggerVerification(authentication, #documentId)")
    public IdentityVerificationResult requestIdentityVerification(UUID documentId) {
        UUID actor = actorId();
        KycDocumentRecord document = repository.findDocument(documentId).orElseThrow(KycService::notFound);
        KycCaseRecord kycCase = repository.lockCase(document.caseId()).orElseThrow(KycService::notFound);
        if (document.status() != KycDocumentStatus.PENDING_REVIEW
                || kycCase.status() != KycCaseStatus.SUBMITTED) {
            throw conflict("KYC_DOCUMENT_TRANSITION_INVALID", "error.kyc.document_transition_invalid");
        }
        IdentityVerificationResult raw;
        try {
            raw = identityVerificationProvider.verify(document.documentTypeCode(), document.detectedMimeType(),
                    storage.read(document.storageKey()));
        } catch (RuntimeException exception) {
            raw = new IdentityVerificationResult("PROVIDER_FAILED",
                    IdentityVerificationResult.Status.UNAVAILABLE, "PROVIDER_ERROR", null);
        }
        if (raw == null) {
            raw = new IdentityVerificationResult("PROVIDER_FAILED",
                    IdentityVerificationResult.Status.UNAVAILABLE, "PROVIDER_ERROR", null);
        }
        String providerCode = safeProviderCode(raw.providerCode());
        String source = safeProviderCode(raw.source());
        IdentityVerificationResult safeResult = new IdentityVerificationResult(providerCode, raw.status(), source,
                validConfidence(raw.confidence()) ? raw.confidence() : null);
        repository.insertIdentityVerification(UUID.randomUUID(), kycCase.id(), document.id(), providerCode,
                safeResult.status().name(), source, safeResult.confidence());
        audit(kycCase.id(), document.id(), actor, "IDENTITY_VERIFICATION_RESULT",
                document.status().name(), document.status().name(), safeResult.status().name());
        return safeResult;
    }

    @Transactional
    @PreAuthorize("@kycAuthorizationPolicy.canReadContent(authentication, #documentId)")
    public KycDocumentContent readDocumentContent(UUID caseId, UUID documentId) {
        UUID actor = actorId();
        KycDocumentRecord document = repository.findDocument(documentId).orElseThrow(KycService::notFound);
        if (!document.caseId().equals(caseId)) {
            throw notFound();
        }
        byte[] bytes = storage.read(document.storageKey());
        audit(document.caseId(), documentId, actor, "DOCUMENT_READ", document.status().name(),
                document.status().name(), null);
        return new KycDocumentContent(document.detectedMimeType(), bytes);
    }

    private KycCaseRecord requireCase(UUID caseId) {
        return repository.findCase(caseId).orElseThrow(KycService::notFound);
    }

    private KycCaseResponse view(KycCaseRecord kycCase) {
        List<KycDocumentResponse> documents = repository.listDocuments(kycCase.id()).stream()
                .map(KycDocumentResponse::from).toList();
        return KycCaseResponse.from(kycCase, documents);
    }

    private KycDocumentTypeRecord requireDocumentType(String code) {
        KycDocumentTypeRecord type = repository.findDocumentType(code);
        if (type == null) {
            throw badRequest("KYC_DOCUMENT_TYPE_UNKNOWN", "error.kyc.document_type_unknown");
        }
        return type;
    }

    private Map<String, KycDocumentRecord> latestDocuments(List<KycDocumentRecord> documents) {
        Map<String, KycDocumentRecord> latest = new LinkedHashMap<>();
        for (KycDocumentRecord document : documents) {
            KycDocumentRecord previous = latest.get(document.documentTypeCode());
            if (previous == null || document.version() > previous.version()) {
                latest.put(document.documentTypeCode(), document);
            }
        }
        return latest;
    }

    private void requireTransition(KycDocumentStatus from, KycDocumentStatus to) {
        if (!from.canTransitionTo(to)) {
            throw conflict("KYC_DOCUMENT_TRANSITION_INVALID", "error.kyc.document_transition_invalid");
        }
    }

    private void transitionCase(KycCaseRecord current, KycCaseStatus next) {
        if (!current.status().canTransitionTo(next)) {
            throw conflict("KYC_CASE_TRANSITION_INVALID", "error.kyc.case_transition_invalid");
        }
    }

    private void markCaseForResubmission(KycCaseRecord current, UUID actor, UUID documentId, String reason) {
        if (current.status().canTransitionTo(KycCaseStatus.NEEDS_RESUBMISSION)) {
            repository.updateCaseStatus(current.id(), KycCaseStatus.NEEDS_RESUBMISSION);
            audit(current.id(), documentId, actor, "CASE_NEEDS_RESUBMISSION", current.status().name(),
                    KycCaseStatus.NEEDS_RESUBMISSION.name(), reason);
        }
    }

    private Map<String, String> filterExtractedFields(KycDocumentTypeRecord type, Map<String, String> fields) {
        Set<String> allowed = new java.util.HashSet<>(type.requiredFields());
        allowed.addAll(type.consistencyFields());
        if (type.requiresExpiryDate()) {
            allowed.add("expiry_date");
        }
        Map<String, String> filtered = new LinkedHashMap<>();
        if (fields == null) {
            return filtered;
        }
        for (String code : allowed) {
            String value = fields.get(code);
            if (value != null && !value.isBlank() && value.length() <= 512) {
                filtered.put(code, value.strip());
            }
        }
        return filtered;
    }

    private List<Map<String, String>> readPreviousFields(UUID caseId) {
        List<Map<String, String>> previous = new ArrayList<>();
        for (byte[] encrypted : repository.latestEncryptedExtractionFields(caseId)) {
            try {
                previous.add(objectMapper.readValue(dataCipher.decrypt(encrypted), STRING_MAP));
            } catch (IOException exception) {
                throw new IllegalStateException("Stored extraction data is unavailable");
            }
        }
        return previous;
    }

    private byte[] writeFields(Map<String, String> fields) {
        try {
            return objectMapper.writeValueAsBytes(fields);
        } catch (IOException exception) {
            throw new IllegalStateException("Extraction data could not be encoded");
        }
    }

    private UUID caseIdOf(KycDocumentRecord document) {
        return document.caseId();
    }

    private String sha256(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is unavailable");
        }
    }

    private boolean validConfidence(BigDecimal confidence) {
        return confidence != null && confidence.compareTo(BigDecimal.ZERO) >= 0
                && confidence.compareTo(BigDecimal.ONE) <= 0;
    }

    private String safeProviderCode(String value) {
        return value != null && PROVIDER_CODE.matcher(value).matches() ? value : "UNTRUSTED_PROVIDER";
    }

    private UUID actorId() {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        if (authentication == null || !(authentication.getPrincipal() instanceof IdentityPrincipal principal)) {
            throw new AccessDeniedException("Authenticated identity principal is required");
        }
        return principal.getUserId();
    }

    private void audit(UUID caseId, UUID documentId, UUID actorId, String eventCode,
            String previousState, String newState, String reasonCode) {
        AuditOutcome outcome = switch (eventCode) {
            case "MALWARE_SCAN_UNAVAILABLE" -> AuditOutcome.UNAVAILABLE;
            case "MALWARE_DETECTED", "REVIEW_DECLINED" -> AuditOutcome.REJECTED;
            case "IDENTITY_VERIFICATION_RESULT" -> "UNAVAILABLE".equals(reasonCode)
                    || "NOT_CONFIGURED".equals(reasonCode)
                    ? AuditOutcome.UNAVAILABLE
                    : "REJECTED".equals(reasonCode) || "FAILED".equals(reasonCode)
                            ? AuditOutcome.FAILURE : AuditOutcome.SUCCESS;
            default -> AuditOutcome.SUCCESS;
        };
        auditEvents.record(AuditEventDraft.user(actorId, "KYC." + eventCode, "KYC", caseId,
                "KYC_CASE", caseId, documentId, previousState, newState,
                outcome, reasonCode, eventCode));
    }

    private void registerRollbackCleanup(String storageKey) {
        if (TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    if (status != STATUS_COMMITTED) {
                        try {
                            storage.delete(storageKey);
                        } catch (RuntimeException ignored) {
                            // Cleanup failure is not allowed to replace the transaction failure.
                        }
                    }
                }
            });
        }
    }

    private static KycException notFound() {
        return new KycException(HttpStatus.NOT_FOUND, "KYC_RESOURCE_NOT_FOUND", "error.not_found");
    }

    private static KycException conflict(String code, String messageKey) {
        return new KycException(HttpStatus.CONFLICT, code, messageKey);
    }

    private static KycException badRequest(String code, String messageKey) {
        return new KycException(HttpStatus.BAD_REQUEST, code, messageKey);
    }
}
