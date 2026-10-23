package com.example.platform.customer.domain;

public final class CustomerProfileAlreadyExistsException extends RuntimeException {

    public CustomerProfileAlreadyExistsException() {
        super("A customer profile is already linked to this identity account");
    }
}
