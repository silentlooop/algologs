package com.algologs.auth;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Local development: prints the code instead of emailing it. Used when no Resend key is set. */
public class LoggingEmailSender implements EmailSender {

    private static final Logger log = LoggerFactory.getLogger(LoggingEmailSender.class);

    @Override
    public void sendSignInCode(String email, String code) {
        log.warn("No RESEND_API_KEY: sign-in code for {} is {}", email, code);
    }
}
