package com.example.platform.persistence.probe;

import org.springframework.data.jpa.repository.JpaRepository;

public interface PlatformMigrationProbeRepository extends JpaRepository<PlatformMigrationProbe, Short> {
}
