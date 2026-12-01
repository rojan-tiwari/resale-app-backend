package com.resalemarket.user.dto;

/**
 * What the {@code auth} module hands to {@link com.resalemarket.user.UserService} to create an account.
 * Carries a password <em>hash</em>, never the plain password; {@code phone} may be {@code null}. {@code acceptedTermsVersion} is the version of
 * the terms the person agreed to on the sign-up form, or {@code null}.
 */
public record NewUser(String email, String passwordHash, String displayName, String phone, String acceptedTermsVersion) {

    /** An account that did not go through the sign-up form (the first administrator), so no terms were accepted on its behalf. */
    public NewUser(String email, String passwordHash, String displayName, String phone) {
        this(email, passwordHash, displayName, phone, null);
    }

    /** Keeps the hash out of logs. */
    @Override
    public String toString() {
        return "NewUser[displayName=" + displayName + "]";
    }
}
