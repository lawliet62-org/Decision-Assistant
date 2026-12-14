package com.decisionassistant.identity;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.security.oauth2.client.oidc.userinfo.OidcUserRequest;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * ID token claim이 실제 OidcUserService 변환을 거쳐 provision 규칙에 도달하는지 확인한다. userinfo endpoint가 없는
 * registration이므로 네트워크를 호출하지 않는다.
 */
@ExtendWith(MockitoExtension.class)
class OidcApplicationUserServiceTest {

    private static final String ISSUER = "https://issuer.example.test";
    private static final String ALLOWED = "allowed@example.test";

    @Mock ApplicationUserRepository users;
    @Mock ExternalIdentityRepository identities;

    OidcApplicationUserService service;

    @BeforeEach
    void setUp() {
        var environment = new MockEnvironment();
        environment.setActiveProfiles("oidc");
        var policy = new AllowedEmailPolicy(new AuthProperties(List.of(ALLOWED), "https://app.example.test"), environment);
        service = new OidcApplicationUserService(new UserProvisioningService(users, identities, policy));
        lenient().when(identities.findByIssuerAndSubject(any(), any())).thenReturn(Optional.empty());
        lenient().when(users.findByEmailNormalized(any())).thenReturn(Optional.empty());
        lenient().when(users.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
        lenient().when(identities.saveAndFlush(any())).thenAnswer(invocation -> invocation.getArgument(0));
    }

    @Test
    void returnsTheIdTokenUserAfterProvisioningIt() {
        var user = service.loadUser(request(claims(Map.of("email", "Allowed@Example.test", "email_verified", true))));

        assertThat(user.getSubject()).isEqualTo("fixture-subject");
        assertThat(user.getEmail()).isEqualTo("Allowed@Example.test");
        assertThat(user.getIdToken().getTokenValue()).isEqualTo("fixture-id-token");
        verify(identities).findByIssuerAndSubject(ISSUER, "fixture-subject");
        verify(users).saveAndFlush(any(ApplicationUser.class));
        verify(identities).saveAndFlush(any(ExternalIdentity.class));
    }

    @Test
    void stringEmailVerifiedClaimIsConvertedBeforeTheAllowlistCheck() {
        var user = service.loadUser(request(claims(Map.of("email", ALLOWED, "email_verified", "true"))));

        assertThat(user.getEmailVerified()).isTrue();
        verify(users).saveAndFlush(any(ApplicationUser.class));
    }

    @Test
    void missingEmailClaimIsDenied() {
        assertDenied(claims(Map.of("email_verified", true)));
    }

    @Test
    void missingEmailVerifiedClaimIsDenied() {
        assertDenied(claims(Map.of("email", ALLOWED)));
    }

    @Test
    void falseEmailVerifiedClaimIsDenied() {
        assertDenied(claims(Map.of("email", ALLOWED, "email_verified", "false")));
        assertDenied(claims(Map.of("email", ALLOWED, "email_verified", false)));
    }

    @Test
    void emailOutsideTheAllowlistIsDenied() {
        assertDenied(claims(Map.of("email", "allowed@example.test.evil", "email_verified", true)));
    }

    private void assertDenied(Map<String, Object> claims) {
        assertThatThrownBy(() -> service.loadUser(request(claims)))
                .isInstanceOfSatisfying(OAuth2AuthenticationException.class,
                        denied -> assertThat(denied.getError().getErrorCode()).isEqualTo("access_denied"));
        verify(users, never()).saveAndFlush(any());
        verify(identities, never()).saveAndFlush(any());
        verifyNoInteractions(identities);
    }

    private static Map<String, Object> claims(Map<String, Object> extra) {
        var claims = new HashMap<String, Object>();
        claims.put("iss", ISSUER);
        claims.put("sub", "fixture-subject");
        claims.put("aud", List.of("fixture-client"));
        claims.put("name", "Fixture User");
        claims.putAll(extra);
        return claims;
    }

    private static OidcUserRequest request(Map<String, Object> claims) {
        var registration = ClientRegistration.withRegistrationId("auth0")
                .clientId("fixture-client")
                .clientSecret("fixture-secret")
                .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                .redirectUri("https://app.example.test/login/oauth2/code/auth0")
                .scope("openid", "email")
                .authorizationUri(ISSUER + "/authorize")
                .tokenUri(ISSUER + "/oauth/token")
                .build();
        var now = Instant.now();
        var accessToken = new OAuth2AccessToken(OAuth2AccessToken.TokenType.BEARER, "fixture-access-token",
                now, now.plusSeconds(60));
        return new OidcUserRequest(registration, accessToken,
                new OidcIdToken("fixture-id-token", now, now.plusSeconds(60), claims));
    }
}
