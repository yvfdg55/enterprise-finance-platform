package com.example.platform.customer.domain;

public final class CustomerProfileTypeMismatchException extends RuntimeException {

    public CustomerProfileTypeMismatchException() {
        super("Customer details do not match the profile type");
    }
}
