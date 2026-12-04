package com.decisionassistant.identity;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;

import java.net.MalformedURLException;
import java.net.URL;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class UserProvisioningServiceTest {

    private static final String ISSUER = "https://tenant.example.com/";
    private static final String SUBJECT = "auth0|subject";

    @Mock ApplicationUserRepository users;
    @Mock ExternalIdentityRepository identities;
    @Mock AllowedEmailPolicy allowedEmails;
    @Mock OidcUser oidcUser;

    UserProvisioningService service;

    @BeforeEach
    void setUp() throws MalformedURLException {
        service = new UserProvisioningService(users, identities, allowedEmails);
        when(oidcUser.getEmail()).thenReturn("Person@Example.com");
        when(oidcUser.getEmailVerified()).thenReturn(true);
        lenient().when(oidcUser.getIssuer()).thenReturn(new URL(ISSUER));
        lenient().when(oidcUser.getSubject()).thenReturn(SUBJECT);
        lenient().when(oidcUser.getFullName()).thenReturn("Person");
    }

    @Test
    void provisionsAnAllowedVerifiedIdentity() {
        when(allowedEmails.allows("person@example.com")).thenReturn(true);
        when(identities.findByIssuerAndSubject(ISSUER, SUBJECT)).thenReturn(Optional.empty());
        when(users.findByEmailNormalized("person@example.com")).thenReturn(Optional.empty());
        when(users.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(identities.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));

        var result = service.provision(oidcUser);

        var savedUser = ArgumentCaptor.forClass(ApplicationUser.class);
        verify(users).saveAndFlush(savedUser.capture());
        assertThat(result).isSameAs(savedUser.getValue());
        assertThat(result.id()).isNotNull();
        assertThat(result.email()).isEqualTo("Person@Example.com");
        assertThat(result.emailNormalized()).isEqualTo("person@example.com");
        assertThat(result.displayName()).isEqualTo("Person");
        assertThat(result.createdAt()).isNotNull().isEqualTo(result.lastLoginAt());
        assertThat(result.reminderEmailsEnabled()).isTrue();

        var savedIdentity = ArgumentCaptor.forClass(ExternalIdentity.class);
        verify(identities).saveAndFlush(savedIdentity.capture());
        var identity = savedIdentity.getValue();
        assertThat(identity.userId()).isEqualTo(result.id());
        assertThat(identity.issuer()).isEqualTo(ISSUER);
        assertThat(identity.subject()).isEqualTo(SUBJECT);
        assertThat(identity.createdAt()).isEqualTo(result.createdAt());
        assertThat(identity.lastLoginAt()).isEqualTo(result.lastLoginAt());
    }

    @Test
    void rejectsAnEmailOutsideTheAllowlist() {
        when(allowedEmails.allows("person@example.com")).thenReturn(false);

        assertDenied("verified email");
        verifyNoInteractions(identities, users);
    }

    @Test
    void rejectsAnUnverifiedEmail() {
        when(oidcUser.getEmailVerified()).thenReturn(false);
        lenient().when(allowedEmails.allows("person@example.com")).thenReturn(true);

        assertDenied("verified email");
        verify(allowedEmails, never()).allows(any());
        verifyNoInteractions(identities, users);
    }

    @Test
    void rejectsAMissingEmailVerifiedClaim() {
        when(oidcUser.getEmailVerified()).thenReturn(null);
        // allowlist에 있어도 verified 표시가 없으면 거부한다.
        lenient().when(allowedEmails.allows("person@example.com")).thenReturn(true);

        assertDenied("verified email");
        verifyNoInteractions(identities, users);
    }

    @Test
    void rejectsAMissingIssuer() {
        when(allowedEmails.allows("person@example.com")).thenReturn(true);
        when(oidcUser.getIssuer()).thenReturn(null);

        assertDenied("issuer와 subject");
        verifyNoInteractions(identities, users);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void rejectsABlankSubject(String subject) {
        when(allowedEmails.allows("person@example.com")).thenReturn(true);
        when(oidcUser.getSubject()).thenReturn(subject);

        assertDenied("issuer와 subject");
        verifyNoInteractions(identities, users);
    }

    @Test
    void rejectsANullSubject() {
        when(allowedEmails.allows("person@example.com")).thenReturn(true);
        when(oidcUser.getSubject()).thenReturn(null);

        assertDenied("issuer와 subject");
        verifyNoInteractions(identities, users);
    }

    @Test
    void refreshesTheUserAndIdentityForAnExistingLogin() {
        var userId = UUID.randomUUID();
        var existingUser = new ApplicationUser(
                userId, "old@example.com", "old@example.com", "Old Name", Instant.EPOCH);
        var existingIdentity = new ExternalIdentity(userId, ISSUER, SUBJECT, Instant.EPOCH);
        when(allowedEmails.allows("person@example.com")).thenReturn(true);
        when(identities.findByIssuerAndSubject(ISSUER, SUBJECT)).thenReturn(Optional.of(existingIdentity));
        when(users.findById(userId)).thenReturn(Optional.of(existingUser));
        when(users.findByEmailNormalized("person@example.com")).thenReturn(Optional.empty());

        var result = service.provision(oidcUser);

        assertThat(result).isSameAs(existingUser);
        assertThat(result.id()).isEqualTo(userId);
        assertThat(result.email()).isEqualTo("Person@Example.com");
        assertThat(result.emailNormalized()).isEqualTo("person@example.com");
        assertThat(result.displayName()).isEqualTo("Person");
        assertThat(result.createdAt()).isEqualTo(Instant.EPOCH);
        assertThat(result.lastLoginAt()).isAfter(Instant.EPOCH);
        assertThat(existingIdentity.lastLoginAt()).isEqualTo(result.lastLoginAt());
        assertThat(existingIdentity.createdAt()).isEqualTo(Instant.EPOCH);
        verify(users, never()).saveAndFlush(any());
        verify(identities, never()).saveAndFlush(any());
    }

    @Test
    void reLoginWithAnUnchangedEmailIsNotTreatedAsAConflictWithItself() {
        var userId = UUID.randomUUID();
        var existingUser = new ApplicationUser(
                userId, "person@example.com", "person@example.com", "Person", Instant.EPOCH);
        var existingIdentity = new ExternalIdentity(userId, ISSUER, SUBJECT, Instant.EPOCH);
        when(allowedEmails.allows("person@example.com")).thenReturn(true);
        when(identities.findByIssuerAndSubject(ISSUER, SUBJECT)).thenReturn(Optional.of(existingIdentity));
        when(users.findById(userId)).thenReturn(Optional.of(existingUser));
        when(users.findByEmailNormalized("person@example.com")).thenReturn(Optional.of(existingUser));

        var result = service.provision(oidcUser);

        assertThat(result).isSameAs(existingUser);
        assertThat(result.lastLoginAt()).isAfter(Instant.EPOCH);
        verify(users, never()).saveAndFlush(any());
        verify(identities, never()).saveAndFlush(any());
    }

    @Test
    void rejectsAnExistingIdentityWhenItsEmailBelongsToAnotherUser() {
        var userId = UUID.randomUUID();
        var existingUser = new ApplicationUser(
                userId, "old@example.com", "old@example.com", "Old Name", Instant.EPOCH);
        var existingIdentity = new ExternalIdentity(userId, ISSUER, SUBJECT, Instant.EPOCH);
        var otherUser = new ApplicationUser(
                UUID.randomUUID(), "person@example.com", "person@example.com", "Other", Instant.EPOCH);
        when(allowedEmails.allows("person@example.com")).thenReturn(true);
        when(identities.findByIssuerAndSubject(ISSUER, SUBJECT)).thenReturn(Optional.of(existingIdentity));
        when(users.findById(userId)).thenReturn(Optional.of(existingUser));
        when(users.findByEmailNormalized("person@example.com")).thenReturn(Optional.of(otherUser));

        assertDenied("다른 로그인 방식");
        assertThat(existingUser.emailNormalized()).as("거부된 로그인은 기존 사용자를 바꾸지 않는다")
                .isEqualTo("old@example.com");
        assertThat(existingUser.lastLoginAt()).isEqualTo(Instant.EPOCH);
        assertThat(existingIdentity.lastLoginAt()).isEqualTo(Instant.EPOCH);
        verify(users, never()).saveAndFlush(any());
        verify(identities, never()).saveAndFlush(any());
    }

    @ParameterizedTest
    @ValueSource(strings = {ISSUER, "https://other-tenant.example.com/"})
    void rejectsAutomaticLinkingForTheSameEmailFromAnotherIdentity(String issuer) throws MalformedURLException {
        when(oidcUser.getIssuer()).thenReturn(new URL(issuer));
        when(oidcUser.getSubject()).thenReturn("google-oauth2|other-subject");
        var existing = new ApplicationUser(
                UUID.randomUUID(), "person@example.com", "person@example.com", "Existing", Instant.EPOCH);
        when(allowedEmails.allows("person@example.com")).thenReturn(true);
        when(identities.findByIssuerAndSubject(issuer, "google-oauth2|other-subject")).thenReturn(Optional.empty());
        when(users.findByEmailNormalized("person@example.com")).thenReturn(Optional.of(existing));

        assertDenied("처음 사용한 로그인 방식");
        verify(users, never()).saveAndFlush(any());
        verify(identities, never()).saveAndFlush(any());
    }

    @Test
    void concurrentFirstLoginThatLosesTheUserInsertIsDenied() {
        when(allowedEmails.allows("person@example.com")).thenReturn(true);
        when(identities.findByIssuerAndSubject(ISSUER, SUBJECT)).thenReturn(Optional.empty());
        when(users.findByEmailNormalized("person@example.com")).thenReturn(Optional.empty());
        when(users.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate email_normalized"));

        assertDenied("이미 등록된");
        verify(identities, never()).saveAndFlush(any());
    }

    @Test
    void concurrentFirstLoginThatLosesTheIdentityInsertIsDenied() {
        when(allowedEmails.allows("person@example.com")).thenReturn(true);
        when(identities.findByIssuerAndSubject(ISSUER, SUBJECT)).thenReturn(Optional.empty());
        when(users.findByEmailNormalized("person@example.com")).thenReturn(Optional.empty());
        when(users.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        when(identities.saveAndFlush(any())).thenThrow(new DataIntegrityViolationException("duplicate issuer/subject"));

        assertDenied("이미 등록된");
    }

    private void assertDenied(String message) {
        assertThatThrownBy(() -> service.provision(oidcUser))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        denied -> assertThat(denied.getError().getErrorCode()).isEqualTo("access_denied"))
                .hasMessageContaining(message)
                .hasNoCause();
    }
}
