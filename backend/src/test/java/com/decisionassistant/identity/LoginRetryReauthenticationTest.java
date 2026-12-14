package com.decisionassistant.identity;

import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.client.web.OAuth2AuthorizationRequestResolver;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2Error;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/** filter chain 전체는 {@link LoginRetrySecurityTest}가 다루고, 여기서는 그 경로가 거치지 않는 분기를 확인한다. */
class LoginRetryReauthenticationTest {

    private final InMemoryClientRegistrationRepository registrations = new InMemoryClientRegistrationRepository(
            ClientRegistration.withRegistrationId("auth0")
                    .clientId("fixture-client")
                    .clientSecret("fixture-secret")
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                    .redirectUri("https://app.example.test/login/oauth2/code/auth0")
                    .scope("openid")
                    .authorizationUri("https://issuer.example.test/authorize")
                    .tokenUri("https://issuer.example.test/oauth/token")
                    .build());

    private final OAuth2AuthorizationRequestResolver resolver = LoginRetryReauthentication.authorizationRequestResolver(registrations, "/oauth2/authorization");

    @Test
    void explicitRegistrationResolutionAlsoAddsPromptOnlyWhileTheMarkerIsSet() {
        var request = new MockHttpServletRequest("GET", "/api/v1/decisions");
        request.setSession(new MockHttpSession());

        assertThat(resolver.resolve(request, "auth0").getAdditionalParameters()).doesNotContainKey("prompt");

        request.getSession().setAttribute(LoginRetryReauthentication.SESSION_ATTRIBUTE, Boolean.TRUE);
        var retry = resolver.resolve(request, "auth0");
        assertThat(retry.getAdditionalParameters()).containsEntry("prompt", "login");
        assertThat(retry.getAdditionalParameters()).containsEntry("code_challenge_method", "S256");
    }

    @Test
    void markerWithAnotherValueDoesNotRequirePrompt() {
        var request = new MockHttpServletRequest("GET", "/oauth2/authorization/auth0");
        request.setServletPath("/oauth2/authorization/auth0");
        request.getSession().setAttribute(LoginRetryReauthentication.SESSION_ATTRIBUTE, "true");

        assertThat(resolver.resolve(request).getAdditionalParameters()).doesNotContainKey("prompt");
    }

    @Test
    void resolvingWithoutASessionDoesNotCreateOneForTheMarker() {
        var request = new MockHttpServletRequest("GET", "/api/v1/decisions");

        assertThat(resolver.resolve(request, "auth0").getAdditionalParameters()).doesNotContainKey("prompt");
        assertThat(request.getSession(false)).isNull();
    }

    @Test
    void failureSetsTheMarkerBeforeDelegating() throws Exception {
        var request = new MockHttpServletRequest();
        var delegated = new AtomicBoolean();

        LoginRetryReauthentication.requireOnFailure((req, res, exception) -> {
            assertThat(req.getSession().getAttribute(LoginRetryReauthentication.SESSION_ATTRIBUTE)).isEqualTo(Boolean.TRUE);
            delegated.set(true);
        }).onAuthenticationFailure(request, new MockHttpServletResponse(),
                new OAuth2AuthenticationException(new OAuth2Error("access_denied")));

        assertThat(delegated).isTrue();
        assertThat(request.getSession(false)).isNotNull();
    }

    @Test
    void successClearsTheMarkerAndDoesNotCreateASessionWhenThereIsNone() {
        var authentication = new TestingAuthenticationToken("fixture", null);
        var withMarker = new MockHttpServletRequest();
        withMarker.getSession().setAttribute(LoginRetryReauthentication.SESSION_ATTRIBUTE, Boolean.TRUE);
        withMarker.getSession().setAttribute("other", "kept");

        LoginRetryReauthentication.clearOnSuccess().onAuthentication(authentication, withMarker, new MockHttpServletResponse());

        assertThat(withMarker.getSession().getAttribute(LoginRetryReauthentication.SESSION_ATTRIBUTE)).isNull();
        assertThat(withMarker.getSession().getAttribute("other")).isEqualTo("kept");

        var withoutSession = new MockHttpServletRequest();
        LoginRetryReauthentication.clearOnSuccess().onAuthentication(authentication, withoutSession, new MockHttpServletResponse());
        assertThat(withoutSession.getSession(false)).isNull();
    }
}
