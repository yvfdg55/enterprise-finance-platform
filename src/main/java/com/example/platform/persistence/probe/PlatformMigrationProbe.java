package com.example.platform.persistence.probe;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "platform_migration_probe")
public class PlatformMigrationProbe {

    @Id
    @Column(name = "id", nullable = false)
    private Short id;

    protected PlatformMigrationProbe() {
    }

    public PlatformMigrationProbe(short id) {
        this.id = id;
    }

    public Short getId() {
        return id;
    }
}
