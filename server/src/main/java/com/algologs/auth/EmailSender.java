package com.algologs.auth;

/** Delivers sign-in codes. */
public interface EmailSender {

    void sendSignInCode(String email, String code);
}
