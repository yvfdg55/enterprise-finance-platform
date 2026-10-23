package com.example.platform.identity.domain;

public final class IdentityUserStatusTransitionException extends RuntimeException {

    private final IdentityUserStatus currentStatus;
    private final IdentityUserStatus requestedStatus;

    public IdentityUserStatusTransitionException(
            IdentityUserStatus currentStatus,
            IdentityUserStatus requestedStatus) {
        super("Identity user status transition is not allowed");
        this.currentStatus = currentStatus;
        this.requestedStatus = requestedStatus;
    }

    public IdentityUserStatus getCurrentStatus() {
        return currentStatus;
    }

    public IdentityUserStatus getRequestedStatus() {
        return requestedStatus;
    }
}
