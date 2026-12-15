package com.decisionassistant.identity;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.AuthenticationCredentialsNotFoundException;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;

import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class CurrentUserProviderTest {

    private static final String ISSUER = "https://issuer.example.test";
    private static final String SUBJECT = "fixture-subject";

    @Mock ApplicationUserRepository users;
    @Mock ExternalIdentityRepository identities;
    @Mock AllowedEmailPolicy allowedEmails;

    CurrentUserProvider provider;

    @BeforeEach
    void setUp() {
        provider = new CurrentUserProvider(users, identities, allowedEmails);
    }

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void requiresAnAuthentication() {
        assertThatThrownBy(() -> provider.current()).isInstanceOf(AuthenticationCredentialsNotFoundException.class);
        verifyNoInteractions(users, identities, allowedEmails);
    }

    @Test
    void rejectsAnAuthenticationThatIsNotAuthenticated() {
        var principal = new AppUserPrincipal(UUID.randomUUID(), "fixture@example.test", "Fixture");
        authenticate(UsernamePasswordAuthenticationToken.unauthenticated(principal, null));

        assertThatThrownBy(() -> provider.current()).isInstanceOf(AuthenticationCredentialsNotFoundException.class);
        verifyNoInteractions(users, identities, allowedEmails);
    }

    @Test
    void rejectsAnonymousAndUnsupportedPrincipals() {
        authenticate(new AnonymousAuthenticationToken("fixture-key", "anonymousUser",
                AuthorityUtils.createAuthorityList("ROLE_ANONYMOUS")));
        assertThatThrownBy(() -> provider.current()).isInstanceOf(AuthenticationCredentialsNotFoundException.class);

        authenticate(new TestingAuthenticationToken("fixture@example.test", null, "ROLE_USER"));
        assertThatThrownBy(() -> provider.current()).isInstanceOf(AuthenticationCredentialsNotFoundException.class);
        verifyNoInteractions(users, identities, allowedEmails);
    }

    @Test
    void localPrincipalResolvesToTheStoredUser() {
        var userId = UUID.randomUUID();
        authenticate(UsernamePasswordAuthenticationToken.authenticated(
                new AppUserPrincipal(userId, "principal@example.test", "Principal Name"), null,
                AuthorityUtils.createAuthorityList("ROLE_USER")));
        when(users.findById(userId)).thenReturn(Optional.of(
                new ApplicationUser(userId, "Stored@example.test", "stored@example.test", "Stored Name", Instant.EPOCH)));

        assertThat(provider.current()).isEqualTo(new CurrentUser(userId, "Stored@example.test", "Stored Name"));
    }

    @Test
    void localPrincipalWithoutAStoredUserIsRejected() {
        var userId = UUID.randomUUID();
        authenticate(UsernamePasswordAuthenticationToken.authenticated(
                new AppUserPrincipal(userId, "principal@example.test", "Principal"), null,
                AuthorityUtils.createAuthorityList("ROLE_USER")));
        when(users.findById(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> provider.current()).isInstanceOf(AuthenticationCredentialsNotFoundException.class);
    }

    @Test
    void oidcUserResolvesThroughIssuerAndSubjectToTheAllowedInternalUser() {
        var userId = UUID.randomUUID();
        authenticateOidc("claim@example.test");
        when(identities.findByIssuerAndSubject(ISSUER, SUBJECT))
                .thenReturn(Optional.of(new ExternalIdentity(userId, ISSUER, SUBJECT, Instant.EPOCH)));
        when(users.findById(userId)).thenReturn(Optional.of(
                new ApplicationUser(userId, "Stored@example.test", "stored@example.test", "Stored Name", Instant.EPOCH)));
        when(allowedEmails.allows("stored@example.test")).thenReturn(true);

        assertThat(provider.current()).isEqualTo(new CurrentUser(userId, "Stored@example.test", "Stored Name"));
    }

    @Test
    void oidcUserWithoutARegisteredIdentityIsRejected() {
        authenticateOidc("claim@example.test");
        when(identities.findByIssuerAndSubject(ISSUER, SUBJECT)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> provider.current()).isInstanceOf(AuthenticationCredentialsNotFoundException.class);
        verifyNoInteractions(users, allowedEmails);
    }

    @Test
    void oidcIdentityWithoutAStoredUserIsRejected() {
        var userId = UUID.randomUUID();
        authenticateOidc("claim@example.test");
        when(identities.findByIssuerAndSubject(ISSUER, SUBJECT))
                .thenReturn(Optional.of(new ExternalIdentity(userId, ISSUER, SUBJECT, Instant.EPOCH)));
        when(users.findById(userId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> provider.current()).isInstanceOf(AuthenticationCredentialsNotFoundException.class);
    }

    @Test
    void userRemovedFromTheAllowlistAfterLoginLosesAccess() {
        var userId = UUID.randomUUID();
        authenticateOidc("stored@example.test");
        when(identities.findByIssuerAndSubject(ISSUER, SUBJECT))
                .thenReturn(Optional.of(new ExternalIdentity(userId, ISSUER, SUBJECT, Instant.EPOCH)));
        when(users.findById(userId)).thenReturn(Optional.of(
                new ApplicationUser(userId, "stored@example.test", "stored@example.test", "Stored", Instant.EPOCH)));
        when(allowedEmails.allows(any())).thenReturn(false);

        assertThatThrownBy(() -> provider.current()).isInstanceOf(AccessDeniedException.class);
    }

    private void authenticateOidc(String email) {
        var now = Instant.now();
        var idToken = new OidcIdToken("fixture-id-token", now, now.plusSeconds(60),
                Map.of("iss", ISSUER, "sub", SUBJECT, "email", email));
        var user = new DefaultOidcUser(AuthorityUtils.createAuthorityList("OIDC_USER"), idToken);
        authenticate(new OAuth2AuthenticationToken(user, user.getAuthorities(), "auth0"));
    }

    private static void authenticate(Authentication authentication) {
        var context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(authentication);
        SecurityContextHolder.setContext(context);
    }
}
