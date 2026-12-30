package com.algologs.auth;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.algologs.config.AuthBeans;
import com.algologs.config.AuthProperties;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** Real Google token verification (against a test key) with mocked storage. */
class AccountServiceTest {

    private final UserRepository users = mock(UserRepository.class);
    private final AuthIdentityRepository identities = mock(AuthIdentityRepository.class);
    private final AccountService accounts = new AccountService(
            users,
            identities,
            new AuthBeans().googleIdTokenVerifier(
                    GoogleTestTokens.publicKeys(),
                    new AuthProperties("x".repeat(32), "test-client-id", "", "")));

    @BeforeEach
    void saveReturnsItsArgument() {
        when(users.save(any())).thenAnswer(call -> call.getArgument(0));
    }

    @Test
    void validTokenCreatesUserWithProfile() {
        User user = accounts.forGoogle(GoogleTestTokens.token("sub-1", "Ada@Example.com", p -> {}));

        assertThat(user.getEmail()).isEqualTo("ada@example.com");
        assertThat(user.getName()).isEqualTo("Ada Lovelace");
        assertThat(user.getAvatarUrl()).isEqualTo("https://example.com/ada.png");
        verify(identities).save(any());
    }

    @Test
    void linksToExistingEmailUser() {
        User existing = new User("ada@example.com");
        when(users.findByEmail("ada@example.com")).thenReturn(Optional.of(existing));

        assertThat(accounts.forGoogle(GoogleTestTokens.token("sub-2", "ada@example.com", p -> {})))
                .isSameAs(existing);
        verify(identities).save(any());
    }

    @Test
    void rejectsBadTokens() {
        List<String> bad = List.of(
                GoogleTestTokens.token("s", "a@example.com", p -> p.setEmailVerified(false)),
                GoogleTestTokens.token("s", "a@example.com", p -> p.setAudience("someone-else")),
                GoogleTestTokens.token("s", "a@example.com", p -> p.setIssuer("https://evil.example")),
                GoogleTestTokens.token("s", "a@example.com", p -> p.setExpirationTimeSeconds(1000L)),
                "not-a-token");

        for (String token : bad) {
            assertThatThrownBy(() -> accounts.forGoogle(token))
                    .isInstanceOfSatisfying(AuthException.class, e -> assertThat(e.getStatus()).isEqualTo(401));
        }
        verify(users, never()).save(any());
    }
}
