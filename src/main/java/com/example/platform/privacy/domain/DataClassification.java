package com.example.platform.privacy.domain;

public enum DataClassification {
    PUBLIC("public"),
    INTERNAL("internal"),
    CONFIDENTIAL("confidential"),
    HIGHLY_SENSITIVE("highly_sensitive");

    private final String permissionSuffix;

    DataClassification(String permissionSuffix) {
        this.permissionSuffix = permissionSuffix;
    }

    public String permissionSuffix() {
        return permissionSuffix;
    }
}
