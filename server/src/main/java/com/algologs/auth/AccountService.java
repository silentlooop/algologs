package com.algologs.auth;

import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import java.io.IOException;
import java.security.GeneralSecurityException;
import java.util.Locale;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Finds or creates the user behind a proven email or Google account. */
@Service
public class AccountService {

    private final UserRepository users;
    private final AuthIdentityRepository identities;
    private final GoogleIdTokenVerifier google;

    public AccountService(UserRepository users, AuthIdentityRepository identities, GoogleIdTokenVerifier google) {
        this.users = users;
        this.identities = identities;
        this.google = google;
    }

    /** The user who just proved they receive mail at {@code email} (lowercased). */
    @Transactional
    public User forEmail(String email) {
        User user = users.findByEmail(email).orElseGet(() -> users.save(new User(email)));
        link(user, AuthIdentity.EMAIL, email);
        return user;
    }

    /**
     * The user for a Google ID token. The signature, audience, issuer, expiry and {@code email_verified}
     * are all checked; a Google account with the email of an existing user is linked to that user.
     */
    @Transactional
    public User forGoogle(String idToken) {
        GoogleIdToken.Payload payload = verify(idToken);
        String subject = payload.getSubject();
        User user = identities.findByProviderAndProviderUserId(AuthIdentity.GOOGLE, subject)
                .flatMap(identity -> users.findById(identity.getUserId()))
                .orElseGet(() -> {
                    String email = payload.getEmail().toLowerCase(Locale.ROOT);
                    User found = users.findByEmail(email).orElseGet(() -> users.save(new User(email)));
                    link(found, AuthIdentity.GOOGLE, subject);
                    return found;
                });
        user.setProfile((String) payload.get("name"), (String) payload.get("picture"));
        return users.save(user);
    }

    private GoogleIdToken.Payload verify(String idToken) {
        GoogleIdToken token;
        try {
            token = google.verify(idToken);
        } catch (IllegalArgumentException e) {
            token = null; // not a JWT at all
        } catch (IOException | GeneralSecurityException e) {
            throw new AuthException(503, "GOOGLE_UNAVAILABLE", "Couldn't reach Google. Please try again.");
        }
        if (token == null || token.getPayload().getEmail() == null
                || !Boolean.TRUE.equals(token.getPayload().getEmailVerified())) {
            throw new AuthException(401, "INVALID_GOOGLE_TOKEN", "Google sign-in failed. Please try again.");
        }
        return token.getPayload();
    }

    private void link(User user, String provider, String providerUserId) {
        if (identities.findByProviderAndProviderUserId(provider, providerUserId).isEmpty()) {
            identities.save(new AuthIdentity(user.getId(), provider, providerUserId));
        }
    }
}
