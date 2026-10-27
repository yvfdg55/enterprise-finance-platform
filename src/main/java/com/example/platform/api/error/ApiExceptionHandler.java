package com.example.platform.api.error;

import jakarta.validation.ConstraintViolationException;
import jakarta.persistence.EntityNotFoundException;
import com.example.platform.audit.domain.AuditQueryException;
import com.example.platform.identity.authentication.LoginRateLimitExceededException;
import com.example.platform.identity.mfa.application.MfaAlreadyEnabledException;
import com.example.platform.identity.mfa.application.MfaEncryptionUnavailableException;
import com.example.platform.identity.mfa.application.MfaInvalidChallengeException;
import com.example.platform.identity.mfa.application.MfaInvalidEnrollmentCodeException;
import com.example.platform.identity.mfa.application.MfaRateLimitExceededException;
import com.example.platform.identity.domain.IdentityUserStatusTransitionException;
import com.example.platform.customer.domain.CustomerProfileAlreadyExistsException;
import com.example.platform.customer.domain.CustomerProfileTypeMismatchException;
import com.example.platform.kyc.domain.KycException;
import com.example.platform.kyc.storage.KycStorageUnavailableException;
import com.example.platform.kyc.storage.KycStoredDataCorruptException;
import com.example.platform.workflow.domain.WorkflowException;
import com.example.platform.ledger.domain.LedgerException;
import com.example.platform.accounts.domain.CustomerAccountException;
import com.example.platform.branch.domain.BankBranchException;
import com.example.platform.privacy.application.PrivacyRedactor;
import com.example.platform.privacy.domain.PrivacyException;
import com.example.platform.transactionengine.domain.FinancialOperationException;
import com.example.platform.transfer.domain.InternalTransferException;
import com.example.platform.payment.domain.PaymentRequestException;
import com.example.platform.card.domain.ExperimentalCardException;
import com.example.platform.deposit.domain.TermDepositException;
import com.example.platform.loan.domain.LoanApplicationException;
import com.example.platform.loan.domain.LoanCreditAssessmentException;
import com.example.platform.loan.domain.LoanRepaymentException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.dao.DataAccessException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.BindException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class ApiExceptionHandler {

    private static final Logger LOGGER = LoggerFactory.getLogger(ApiExceptionHandler.class);

    private final MessageSource messageSource;
    private final PrivacyRedactor privacyRedactor;

    public ApiExceptionHandler(MessageSource messageSource, PrivacyRedactor privacyRedactor) {
        this.messageSource = messageSource;
        this.privacyRedactor = privacyRedactor;
    }

    @ExceptionHandler({BindException.class, ConstraintViolationException.class, HandlerMethodValidationException.class})
    ResponseEntity<ApiErrorResponse> handleValidation(Exception exception) {
        return error(HttpStatus.BAD_REQUEST, "VALIDATION_ERROR", "error.validation");
    }

    @ExceptionHandler(NoResourceFoundException.class)
    ResponseEntity<ApiErrorResponse> handleResourceNotFound(NoResourceFoundException exception) {
        return error(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "error.not_found");
    }

    @ExceptionHandler(EntityNotFoundException.class)
    ResponseEntity<ApiErrorResponse> handleEntityNotFound(EntityNotFoundException exception) {
        return error(HttpStatus.NOT_FOUND, "RESOURCE_NOT_FOUND", "error.not_found");
    }

    @ExceptionHandler(IdentityUserStatusTransitionException.class)
    ResponseEntity<ApiErrorResponse> handleInvalidIdentityStatusTransition(
            IdentityUserStatusTransitionException exception) {
        return error(HttpStatus.CONFLICT, "IDENTITY_STATUS_TRANSITION_INVALID",
                "error.identity.status_transition_invalid");
    }

    @ExceptionHandler(AuditQueryException.class)
    ResponseEntity<ApiErrorResponse> handleInvalidAuditQuery(AuditQueryException exception) {
        return error(HttpStatus.BAD_REQUEST, "AUDIT_QUERY_INVALID", "error.audit.query_invalid");
    }

    @ExceptionHandler(WorkflowException.class)
    ResponseEntity<ApiErrorResponse> handleWorkflowError(WorkflowException exception) {
        return error(exception.getStatus(), exception.getErrorCode(), exception.getMessageKey());
    }

    @ExceptionHandler(LedgerException.class)
    ResponseEntity<ApiErrorResponse> handleLedgerError(LedgerException exception) {
        return error(exception.status(), exception.errorCode(), exception.messageKey());
    }

    @ExceptionHandler(CustomerAccountException.class)
    ResponseEntity<ApiErrorResponse> handleCustomerAccountError(CustomerAccountException exception) {
        return error(exception.status(), exception.code(), exception.messageKey());
    }

    @ExceptionHandler(BankBranchException.class)
    ResponseEntity<ApiErrorResponse> handleBankBranchError(BankBranchException exception) {
        return error(exception.status(), exception.code(), exception.messageKey());
    }

    @ExceptionHandler(PrivacyException.class)
    ResponseEntity<ApiErrorResponse> handlePrivacyError(PrivacyException exception) {
        return error(exception.status(), exception.code(), exception.messageKey());
    }

    @ExceptionHandler(FinancialOperationException.class)
    ResponseEntity<ApiErrorResponse> handleFinancialOperationError(FinancialOperationException exception) {
        return error(exception.status(), exception.errorCode(), exception.messageKey());
    }

    @ExceptionHandler(InternalTransferException.class)
    ResponseEntity<ApiErrorResponse> handleInternalTransferError(InternalTransferException exception) {
        return error(exception.status(), exception.code(), exception.messageKey());
    }

    @ExceptionHandler(PaymentRequestException.class)
    ResponseEntity<ApiErrorResponse> handlePaymentRequestError(PaymentRequestException exception) {
        return error(exception.status(), exception.code(), exception.messageKey());
    }

    @ExceptionHandler(LoanApplicationException.class)
    ResponseEntity<ApiErrorResponse> handleLoanApplicationError(LoanApplicationException exception) {
        return error(exception.status(), exception.code(), exception.messageKey());
    }

    @ExceptionHandler(LoanCreditAssessmentException.class)
    ResponseEntity<ApiErrorResponse> handleLoanCreditAssessmentError(LoanCreditAssessmentException exception) {
        return error(exception.status(), exception.code(), exception.messageKey());
    }

    @ExceptionHandler(LoanRepaymentException.class)
    ResponseEntity<ApiErrorResponse> handleLoanRepaymentError(LoanRepaymentException exception) {
        return error(exception.status(), exception.code(), exception.messageKey());
    }

    @ExceptionHandler(ExperimentalCardException.class)
    ResponseEntity<ApiErrorResponse> handleExperimentalCardError(ExperimentalCardException exception) {
        return error(exception.status(), exception.code(), exception.messageKey());
    }

    @ExceptionHandler(TermDepositException.class)
    ResponseEntity<ApiErrorResponse> handleTermDepositError(TermDepositException exception) {
        return error(exception.status(), exception.code(), exception.messageKey());
    }

    @ExceptionHandler(CustomerProfileAlreadyExistsException.class)
    ResponseEntity<ApiErrorResponse> handleCustomerProfileAlreadyExists(
            CustomerProfileAlreadyExistsException exception) {
        return error(HttpStatus.CONFLICT, "CUSTOMER_PROFILE_EXISTS", "error.customer.profile_exists");
    }

    @ExceptionHandler(CustomerProfileTypeMismatchException.class)
    ResponseEntity<ApiErrorResponse> handleCustomerProfileTypeMismatch(
            CustomerProfileTypeMismatchException exception) {
        return error(HttpStatus.CONFLICT, "CUSTOMER_PROFILE_TYPE_MISMATCH", "error.customer.type_mismatch");
    }

    @ExceptionHandler(KycException.class)
    ResponseEntity<ApiErrorResponse> handleKycError(KycException exception) {
        return error(exception.getStatus(), exception.getErrorCode(), exception.getMessageKey());
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    ResponseEntity<ApiErrorResponse> handleUploadTooLarge(MaxUploadSizeExceededException exception) {
        return error(HttpStatus.PAYLOAD_TOO_LARGE, "KYC_FILE_TOO_LARGE", "error.kyc.file_too_large");
    }

    @ExceptionHandler(KycStorageUnavailableException.class)
    ResponseEntity<ApiErrorResponse> handleKycStorageUnavailable(KycStorageUnavailableException exception) {
        return error(HttpStatus.SERVICE_UNAVAILABLE, "KYC_STORAGE_UNAVAILABLE", "error.kyc.storage_unavailable");
    }

    @ExceptionHandler(KycStoredDataCorruptException.class)
    ResponseEntity<ApiErrorResponse> handleKycStoredDataCorrupt(KycStoredDataCorruptException exception) {
        String traceId = TraceIdFilter.currentTraceId();
        LOGGER.error("KYC stored payload authentication failed traceId={}", privacyRedactor.redact(traceId));
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "KYC_STORED_DATA_UNAVAILABLE", "error.internal", traceId);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ApiErrorResponse> handleMethodNotAllowed(HttpRequestMethodNotSupportedException exception) {
        return error(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "error.method_not_allowed");
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ResponseEntity<ApiErrorResponse> handleUnsupportedMediaType(HttpMediaTypeNotSupportedException exception) {
        return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE", "error.unsupported_media_type");
    }

    @ExceptionHandler({
            HttpMessageNotReadableException.class,
            ServletRequestBindingException.class,
            MethodArgumentTypeMismatchException.class
    })
    ResponseEntity<ApiErrorResponse> handleBadRequest(Exception exception) {
        return error(HttpStatus.BAD_REQUEST, "INVALID_REQUEST", "error.bad_request");
    }

    @ExceptionHandler(AuthenticationException.class)
    ResponseEntity<ApiErrorResponse> handleAuthenticationFailure(AuthenticationException exception) {
        return error(HttpStatus.UNAUTHORIZED, "INVALID_CREDENTIALS", "error.auth.invalid_credentials");
    }

    @ExceptionHandler(AccessDeniedException.class)
    ResponseEntity<ApiErrorResponse> handleMethodAccessDenied(AccessDeniedException exception) {
        return error(HttpStatus.FORBIDDEN, "FORBIDDEN", "error.security.forbidden");
    }

    @ExceptionHandler(LoginRateLimitExceededException.class)
    ResponseEntity<ApiErrorResponse> handleLoginRateLimit(LoginRateLimitExceededException exception) {
        return error(HttpStatus.TOO_MANY_REQUESTS, "LOGIN_RATE_LIMITED", "error.auth.rate_limited");
    }

    @ExceptionHandler(MfaInvalidChallengeException.class)
    ResponseEntity<ApiErrorResponse> handleMfaChallengeFailure(MfaInvalidChallengeException exception) {
        return error(HttpStatus.UNAUTHORIZED, "MFA_INVALID_CHALLENGE", "error.mfa.invalid_challenge");
    }

    @ExceptionHandler(MfaInvalidEnrollmentCodeException.class)
    ResponseEntity<ApiErrorResponse> handleMfaEnrollmentFailure(MfaInvalidEnrollmentCodeException exception) {
        return error(HttpStatus.BAD_REQUEST, "MFA_INVALID_ENROLLMENT_CODE", "error.mfa.invalid_enrollment_code");
    }

    @ExceptionHandler(MfaEncryptionUnavailableException.class)
    ResponseEntity<ApiErrorResponse> handleMfaEncryptionUnavailable(MfaEncryptionUnavailableException exception) {
        return error(HttpStatus.SERVICE_UNAVAILABLE, "MFA_ENCRYPTION_UNAVAILABLE", "error.mfa.encryption_unavailable");
    }

    @ExceptionHandler(MfaAlreadyEnabledException.class)
    ResponseEntity<ApiErrorResponse> handleMfaAlreadyEnabled(MfaAlreadyEnabledException exception) {
        return error(HttpStatus.CONFLICT, "MFA_ALREADY_ENABLED", "error.mfa.already_enabled");
    }

    @ExceptionHandler(MfaRateLimitExceededException.class)
    ResponseEntity<ApiErrorResponse> handleMfaRateLimit(MfaRateLimitExceededException exception) {
        return error(HttpStatus.TOO_MANY_REQUESTS, "MFA_RATE_LIMITED", "error.mfa.rate_limited");
    }

    @ExceptionHandler(DataAccessException.class)
    ResponseEntity<ApiErrorResponse> handleDataAccessFailure(DataAccessException exception) {
        String traceId = TraceIdFilter.currentTraceId();
        LOGGER.error("API data access error code=DATA_ACCESS_ERROR traceId={}", privacyRedactor.redact(traceId));
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "DATA_ACCESS_ERROR", "error.data_access", traceId);
    }

    @ExceptionHandler(Exception.class)
    ResponseEntity<ApiErrorResponse> handleUnexpectedError(Exception exception) {
        String traceId = TraceIdFilter.currentTraceId();
        LOGGER.error("Unhandled API error code=INTERNAL_ERROR traceId={}", privacyRedactor.redact(traceId));
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR", "error.internal", traceId);
    }

    private ResponseEntity<ApiErrorResponse> error(HttpStatus status, String code, String messageKey) {
        return error(status, code, messageKey, TraceIdFilter.currentTraceId());
    }

    private ResponseEntity<ApiErrorResponse> error(
            HttpStatus status,
            String code,
            String messageKey,
            String traceId) {
        String message = privacyRedactor.redact(
                messageSource.getMessage(messageKey, null, LocaleContextHolder.getLocale()));
        String safeTraceId = privacyRedactor.redact(traceId);
        ApiErrorResponse response = new ApiErrorResponse(
                java.time.Instant.now(), status.value(), code, message, safeTraceId);
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(response);
    }
}
