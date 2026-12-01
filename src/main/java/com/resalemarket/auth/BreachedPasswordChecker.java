package com.resalemarket.auth;

/** Whether a password is known from published data breaches. An implementation must never throw and never log the password. */
@FunctionalInterface
public interface BreachedPasswordChecker {

    boolean isBreached(String password);
}
