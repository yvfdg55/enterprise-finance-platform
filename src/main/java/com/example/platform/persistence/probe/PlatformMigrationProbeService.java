package com.example.platform.persistence.probe;

import java.util.Optional;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PlatformMigrationProbeService {

    private final PlatformMigrationProbeRepository repository;

    public PlatformMigrationProbeService(PlatformMigrationProbeRepository repository) {
        this.repository = repository;
    }

    @Transactional
    public PlatformMigrationProbe record(short id) {
        return repository.saveAndFlush(new PlatformMigrationProbe(id));
    }

    @Transactional(readOnly = true)
    public Optional<PlatformMigrationProbe> find(short id) {
        return repository.findById(id);
    }
}
