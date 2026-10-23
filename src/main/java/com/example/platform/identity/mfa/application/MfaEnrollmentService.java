package com.example.platform.identity.mfa.application;

import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

import com.bastiaanjansen.otp.CounterStorage;
import com.bastiaanjansen.otp.HMACAlgorithm;
import com.bastiaanjansen.otp.SecretGenerator;
import com.bastiaanjansen.otp.TOTPGenerator;
import com.example.platform.identity.mfa.domain.IdentityMfaFactor;
import com.example.platform.identity.mfa.domain.MfaFactorStatus;
import com.example.platform.identity.mfa.persistence.IdentityMfaFactorRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MfaEnrollmentService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private static final int RECOVERY_CODE_COUNT = 10;
    private static final String COUNTER_UPDATE = """
            UPDATE identity_mfa_factors
               SET last_accepted_counter = ?, updated_at = CURRENT_TIMESTAMP
             WHERE user_id = ? AND status = ?
               AND (last_accepted_counter IS NULL OR last_accepted_counter < ?)
            """;

    private final IdentityMfaFactorRepository factorRepository;
    private final MfaSecretCipher secretCipher;
    private final MfaKeyRing keyRing;
    private final JdbcTemplate jdbcTemplate;
    private final Clock clock;
    private final String issuer;
    private final int totpWindow;
    private final Duration pendingTtl;

    public MfaEnrollmentService(
            IdentityMfaFactorRepository factorRepository,
            MfaSecretCipher secretCipher,
            MfaKeyRing keyRing,
            JdbcTemplate jdbcTemplate,
            Clock clock,
            @Value("${identity.mfa.issuer:Enterprise Finance Platform}") String issuer,
            @Value("${identity.mfa.totp-window:1}") int totpWindow,
            @Value("${identity.mfa.enrollment-pending-ttl:10m}") Duration pendingTtl) {
        if (totpWindow < 0 || totpWindow > 1 || pendingTtl.isNegative() || pendingTtl.isZero()) {
            throw new IllegalArgumentException("MFA window and enrollment lifetime are outside allowed bounds");
        }
        this.factorRepository = factorRepository;
        this.secretCipher = secretCipher;
        this.keyRing = keyRing;
        this.jdbcTemplate = jdbcTemplate;
        this.clock = clock;
        this.issuer = issuer;
        this.totpWindow = totpWindow;
        this.pendingTtl = pendingTtl;
    }

    @Transactional
    public EnrollmentStarted startEnrollment(UUID userId, String loginId) {
        if (!keyRing.isAvailable()) {
            throw new MfaEncryptionUnavailableException();
        }
        String secret = new String(SecretGenerator.generate(), StandardCharsets.US_ASCII);
        Instant expiresAt = clock.instant().plus(pendingTtl);
        String encryptedSecret = secretCipher.encrypt(userId, secret);
        IdentityMfaFactor factor = factorRepository.findByUserId(userId).orElse(null);
        if (factor == null) {
            factorRepository.saveAndFlush(IdentityMfaFactor.pending(userId, encryptedSecret, expiresAt));
        } else {
            if (factor.getStatus() == MfaFactorStatus.ENABLED) {
                throw new MfaAlreadyEnabledException();
            }
            factor.replacePendingSecret(encryptedSecret, expiresAt);
            factorRepository.saveAndFlush(factor);
        }
        try {
            String uri = generator(secret, null).getURI(issuer, loginId).toASCIIString();
            return new EnrollmentStarted(secret, uri, expiresAt);
        } catch (URISyntaxException exception) {
            throw new IllegalStateException("Unable to create TOTP provisioning URI");
        }
    }

    @Transactional
    public List<String> confirmEnrollment(UUID userId, String code) {
        IdentityMfaFactor factor = factorRepository.findByUserId(userId)
                .filter(candidate -> candidate.getStatus() == MfaFactorStatus.PENDING)
                .orElseThrow(MfaInvalidEnrollmentCodeException::new);
        if (!factor.getPendingExpiresAt().isAfter(clock.instant())) {
            throw new MfaInvalidEnrollmentCodeException();
        }
        String secret = secretCipher.decrypt(userId, factor.getSecretCiphertext());
        AtomicLong acceptedCounter = new AtomicLong(-1);
        CounterStorage storage = counterStorage(userId, MfaFactorStatus.PENDING, acceptedCounter);
        if (!generator(secret, storage).verify(code, totpWindow) || acceptedCounter.get() < 0) {
            throw new MfaInvalidEnrollmentCodeException();
        }
        factor.enable(acceptedCounter.get());
        factorRepository.saveAndFlush(factor);
        jdbcTemplate.update("DELETE FROM identity_mfa_recovery_codes WHERE user_id = ?", userId);
        List<String> codes = createRecoveryCodes(userId);
        return List.copyOf(codes);
    }

    @Transactional(readOnly = true)
    public boolean hasEnabledFactor(UUID userId) {
        return factorRepository.findByUserId(userId)
                .map(factor -> factor.getStatus() == MfaFactorStatus.ENABLED)
                .orElse(false);
    }

    @Transactional
    public MfaVerificationMethod verifyEnabledFactor(UUID userId, String code) {
        IdentityMfaFactor factor = factorRepository.findByUserId(userId)
                .filter(candidate -> candidate.getStatus() == MfaFactorStatus.ENABLED)
                .orElse(null);
        if (factor == null) {
            return MfaVerificationMethod.NONE;
        }
        if (code.matches("[0-9]{6}")) {
            if (!keyRing.isAvailable()) {
                throw new MfaEncryptionUnavailableException();
            }
            String secret = secretCipher.decrypt(userId, factor.getSecretCiphertext());
            CounterStorage storage = counterStorage(userId, MfaFactorStatus.ENABLED, new AtomicLong(-1));
            return generator(secret, storage).verify(code, totpWindow)
                    ? MfaVerificationMethod.TOTP : MfaVerificationMethod.NONE;
        }
        String hash = hashRecoveryCode(code);
        int consumed = jdbcTemplate.update(
                "DELETE FROM identity_mfa_recovery_codes WHERE user_id = ? AND code_hash = ?",
                userId, hash);
        return consumed == 1 ? MfaVerificationMethod.RECOVERY_CODE : MfaVerificationMethod.NONE;
    }

    private TOTPGenerator generator(String secret, CounterStorage storage) {
        TOTPGenerator.Builder builder = new TOTPGenerator.Builder(secret)
                .withHOTPGenerator(hotp -> hotp.withPasswordLength(6).withAlgorithm(HMACAlgorithm.SHA1))
                .withPeriod(Duration.ofSeconds(30))
                .withClock(clock);
        if (storage != null) {
            builder.withCounterStorage(storage);
        }
        return builder.build();
    }

    private CounterStorage counterStorage(UUID userId, MfaFactorStatus requiredStatus, AtomicLong acceptedCounter) {
        return counter -> {
            int updated = jdbcTemplate.update(COUNTER_UPDATE,
                    counter, userId, requiredStatus.name(), counter);
            if (updated == 1) {
                acceptedCounter.set(counter);
                return true;
            }
            return false;
        };
    }

    private List<String> createRecoveryCodes(UUID userId) {
        List<String> codes = new ArrayList<>(RECOVERY_CODE_COUNT);
        for (int i = 0; i < RECOVERY_CODE_COUNT; i++) {
            byte[] randomCode = new byte[32];
            RANDOM.nextBytes(randomCode);
            String code = Base64.getUrlEncoder().withoutPadding().encodeToString(randomCode);
            jdbcTemplate.update(
                    "INSERT INTO identity_mfa_recovery_codes (user_id, code_hash) VALUES (?, ?)",
                    userId, hashRecoveryCode(code));
            codes.add(code);
        }
        return codes;
    }

    private String hashRecoveryCode(String code) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(code.getBytes(StandardCharsets.UTF_8));
            return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Required digest algorithm is unavailable");
        }
    }

    public record EnrollmentStarted(String secret, String otpauthUri, Instant expiresAt) {
    }
}
