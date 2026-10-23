package com.example.platform.identity.domain;

public enum IdentityUserStatus {
    PENDING_ACTIVATION,
    ACTIVE,
    SUSPENDED,
    CLOSED;

    public boolean canTransitionTo(IdentityUserStatus target) {
        if (target == null || target == this) {
            return false;
        }
        return switch (this) {
            case PENDING_ACTIVATION -> target == ACTIVE || target == SUSPENDED || target == CLOSED;
            case ACTIVE -> target == SUSPENDED || target == CLOSED;
            case SUSPENDED -> target == ACTIVE || target == CLOSED;
            case CLOSED -> false;
        };
    }
}
