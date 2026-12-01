package com.resalemarket.auth;

/** What the first step of signing in leads to: a session, or the need for a code from the authenticator app. */
public sealed interface LoginResult {

    /** The account has no second step: it is signed in. */
    record SignedIn(AuthSession session) implements LoginResult {
    }

    /** The password was right and the account has two-step sign-in: no session exists until the code is entered. */
    record SecondStepRequired(String challenge, long expiresInSeconds) implements LoginResult {

        /** Keeps the challenge out of logs. */
        @Override
        public String toString() {
            return "SecondStepRequired[]";
        }
    }
}
