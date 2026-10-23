package com.example.platform.kyc.storage;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.PosixFilePermission;
import java.util.EnumSet;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class EncryptedDocumentStorage {

    private final Path root;
    private final KycDataCipher cipher;

    public EncryptedDocumentStorage(
            @Value("${kyc.storage.root-directory:/var/lib/enterprise-finance-platform/kyc-private}") String root,
            KycDataCipher cipher) {
        this.root = Path.of(root).toAbsolutePath().normalize();
        this.cipher = cipher;
    }

    public String store(byte[] clearBytes) {
        String storageKey = UUID.randomUUID() + ".bin";
        Path temporary = null;
        try {
            createPrivateRoot();
            temporary = Files.createTempFile(root, ".upload-", ".part");
            setPermissions(temporary, EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
            Files.write(temporary, cipher.encrypt(clearBytes));
            Path destination = resolve(storageKey);
            try {
                Files.move(temporary, destination, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporary, destination);
            }
            setPermissions(destination, EnumSet.of(PosixFilePermission.OWNER_READ, PosixFilePermission.OWNER_WRITE));
            return storageKey;
        } catch (IOException exception) {
            throw new KycStorageUnavailableException();
        } finally {
            if (temporary != null) {
                try {
                    Files.deleteIfExists(temporary);
                } catch (IOException ignored) {
                    // Temporary ciphertext has owner-only permissions and no identifying filename.
                }
            }
        }
    }

    public byte[] read(String storageKey) {
        try {
            return cipher.decrypt(Files.readAllBytes(resolve(storageKey)));
        } catch (IOException exception) {
            throw new KycStorageUnavailableException();
        }
    }

    public void delete(String storageKey) {
        try {
            Files.deleteIfExists(resolve(storageKey));
        } catch (IOException exception) {
            throw new KycStorageUnavailableException();
        }
    }

    private void createPrivateRoot() throws IOException {
        Files.createDirectories(root);
        setPermissions(root, EnumSet.of(PosixFilePermission.OWNER_READ,
                PosixFilePermission.OWNER_WRITE, PosixFilePermission.OWNER_EXECUTE));
    }

    private Path resolve(String storageKey) {
        if (storageKey == null || !storageKey.matches("[0-9a-fA-F-]{36}\\.bin")) {
            throw new KycStorageUnavailableException();
        }
        Path candidate = root.resolve(storageKey).normalize();
        if (!candidate.getParent().equals(root)) {
            throw new KycStorageUnavailableException();
        }
        return candidate;
    }

    private void setPermissions(Path path, EnumSet<PosixFilePermission> permissions) throws IOException {
        try {
            Files.setPosixFilePermissions(path, permissions);
        } catch (UnsupportedOperationException ignored) {
            if (!path.toFile().setReadable(false, false) || !path.toFile().setWritable(false, false)
                    || !path.toFile().setReadable(true, true) || !path.toFile().setWritable(true, true)) {
                throw new IOException("Could not restrict private file permissions");
            }
            if (permissions.contains(PosixFilePermission.OWNER_EXECUTE) && !path.toFile().setExecutable(true, true)) {
                throw new IOException("Could not restrict private directory permissions");
            }
        }
    }
}
