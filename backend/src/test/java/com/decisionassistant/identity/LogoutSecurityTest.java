package com.decisionassistant.identity;

import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextImpl;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.client.registration.ClientRegistration;
import org.springframework.security.oauth2.client.registration.InMemoryClientRegistrationRepository;
import org.springframework.security.oauth2.core.AuthorizationGrantType;
import org.springframework.security.oauth2.core.oidc.OidcIdToken;
import org.springframework.security.oauth2.core.oidc.user.DefaultOidcUser;
import org.springframework.security.web.context.HttpSessionSecurityContextRepository;
import org.springframework.test.context.junit.jupiter.web.SpringJUnitWebConfig;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.web.servlet.config.annotation.EnableWebMvc;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.emptyOrNullString;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.startsWith;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 운영 OIDC filter chain의 로그아웃·CSRF·접근 경로 규칙을 MockMvc로 확인한다(api-contract 인증 절, architecture 보안 기준).
 */
@SpringJUnitWebConfig(LogoutSecurityTest.WebConfig.class)
class LogoutSecurityTest {
    private static final String ISSUER = "https://issuer.example.test";
    private static final String APP_URL = "https://app.example.test";
    private static final String LOGOUT_ENDPOINT = ISSUER + "/oidc/logout";
    private static final UUID USER_ID = UUID.fromString("00000000-0000-0000-0000-0000000000aa");

    @Autowired
    WebApplicationContext context;

    private MockMvc mvc;

    @BeforeEach
    void setUp() {
        mvc = MockMvcBuilders.webAppContextSetup(context).apply(springSecurity()).build();
    }

    @Test
    void rotatedCookieRejectsStaleFormAndCurrentFormInvalidatesExistingSession() throws Exception {
        var session = authenticatedSession();

        var currentToken = new Cookie("XSRF-TOKEN", "rotated-token");
        mvc.perform(post("/logout").secure(true).session(session).cookie(currentToken).param("_csrf", "old-token"))
                .andExpect(status().isForbidden());
        mvc.perform(get("/api/v1/me").secure(true).session(session)).andExpect(status().isOk());

        mvc.perform(post("/logout").secure(true).session(session).cookie(currentToken).param("_csrf", currentToken.getValue()))
                .andExpect(status().isFound())
                .andExpect(header().string("Location", startsWith(LOGOUT_ENDPOINT + "?")));

        assertThat(session.isInvalid()).isTrue();
        mvc.perform(get("/api/v1/me").secure(true).session(session)).andExpect(status().isUnauthorized());
    }

    @Test
    void logoutRequiresPostSoAGetLeavesTheSessionValid() throws Exception {
        var session = authenticatedSession();

        // Spring Security의 확인 화면만 보이고 로그아웃은 일어나지 않는다.
        mvc.perform(get("/logout").secure(true).session(session))
                .andExpect(header().doesNotExist("Location"));

        assertThat(session.isInvalid()).isFalse();
        mvc.perform(get("/api/v1/me").secure(true).session(session)).andExpect(status().isOk());
    }

    @Test
    void apiStateChangeRequiresTheCsrfHeaderToMatchTheCookie() throws Exception {
        var session = authenticatedSession();
        var cookie = new Cookie("XSRF-TOKEN", "fixture-csrf");

        mvc.perform(post("/api/v1/me").secure(true).session(session))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/me").secure(true).session(session).cookie(cookie))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/me").secure(true).session(session).header("X-XSRF-TOKEN", "fixture-csrf"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/me").secure(true).session(session).cookie(cookie).header("X-XSRF-TOKEN", "other-csrf"))
                .andExpect(status().isForbidden());
        mvc.perform(post("/api/v1/me").secure(true).session(session).cookie(cookie).header("X-CSRF-TOKEN", "fixture-csrf"))
                .andExpect(status().isForbidden());

        // 보안 검사를 통과하면 이 endpoint는 GET만 있으므로 405다.
        mvc.perform(post("/api/v1/me").secure(true).session(session).cookie(cookie).header("X-XSRF-TOKEN", "fixture-csrf"))
                .andExpect(status().isMethodNotAllowed());
    }

    @Test
    void meIssuesAReadableSecureLaxCsrfCookie() throws Exception {
        mvc.perform(get("/api/v1/me").secure(true).session(authenticatedSession()))
                .andExpect(status().isOk())
                .andExpect(cookie().exists("XSRF-TOKEN"))
                .andExpect(cookie().value("XSRF-TOKEN", not(emptyOrNullString())))
                .andExpect(cookie().httpOnly("XSRF-TOKEN", false))
                .andExpect(cookie().secure("XSRF-TOKEN", true))
                .andExpect(cookie().path("XSRF-TOKEN", "/"))
                .andExpect(cookie().sameSite("XSRF-TOKEN", "Lax"));
    }

    @Test
    void meReturnsOnlyTheInternalUserSummary() throws Exception {
        mvc.perform(get("/api/v1/me").secure(true).session(authenticatedSession()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(USER_ID.toString()))
                .andExpect(jsonPath("$.email").value("fixture@example.test"))
                .andExpect(jsonPath("$.displayName").value("Fixture User"))
                .andExpect(jsonPath("$.*", hasSize(3)));
    }

    @Test
    void onlyHealthAndInfoActuatorEndpointsSkipAuthentication() throws Exception {
        // 이 context에는 actuator handler가 없으므로 보안 검사를 통과하면 404다.
        mvc.perform(get("/actuator/health").secure(true)).andExpect(status().isNotFound());
        mvc.perform(get("/actuator/info").secure(true)).andExpect(status().isNotFound());
        for (var path : new String[]{"/actuator/env", "/actuator/configprops", "/actuator/heapdump", "/actuator"}) {
            mvc.perform(get(path).secure(true).accept(MediaType.TEXT_HTML))
                    .andExpect(status().isFound())
                    .andExpect(header().string("Location", "/oauth2/authorization/auth0"));
        }
    }

    @Test
    void openApiDocumentIsDeniedEvenToAuthenticatedUsers() throws Exception {
        var session = authenticatedSession();

        mvc.perform(get("/api/openapi").secure(true).session(session)).andExpect(status().isForbidden());
        mvc.perform(get("/swagger-ui/index.html").secure(true).session(session)).andExpect(status().isForbidden());
        mvc.perform(get("/api/openapi").secure(true)).andExpect(status().isUnauthorized());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/openapi.yaml", "/api/openapi/public", "/api/openapi.yaml/public", "/api/openapi/swagger-config", "/api/openapi/"})
    void openApiDocumentVariantsAreDeniedEvenToAuthenticatedUsers(String path) throws Exception {
        mvc.perform(get(path).secure(true).session(authenticatedSession())).andExpect(status().isForbidden());
        mvc.perform(get(path).secure(true)).andExpect(status().isUnauthorized());
    }

    @Test
    void openApiDenialDoesNotCoverTheVersionedApi() throws Exception {
        mvc.perform(get("/api/v1/me").secure(true).session(authenticatedSession())).andExpect(status().isOk());
    }

    @Test
    void unauthenticatedApiRequestsGetUnauthorizedInsteadOfALoginRedirect() throws Exception {
        for (var path : new String[]{"/api/v1/me", "/api/v1/decisions", "/api/unknown"}) {
            mvc.perform(get(path).secure(true))
                    .andExpect(status().isUnauthorized())
                    .andExpect(header().doesNotExist("Location"));
        }
    }

    @Test
    void crossOriginRequestsAreNotGrantedCorsAccess() throws Exception {
        mvc.perform(options("/api/v1/me").secure(true)
                        .header("Origin", "https://other.example.test")
                        .header("Access-Control-Request-Method", "POST"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Credentials"));
        mvc.perform(get("/api/v1/me").secure(true).session(authenticatedSession())
                        .header("Origin", "https://other.example.test"))
                .andExpect(header().doesNotExist("Access-Control-Allow-Origin"));
    }

    private MockHttpSession authenticatedSession() {
        var session = new MockHttpSession(context.getServletContext());
        var now = Instant.now();
        var idToken = new OidcIdToken("fixture-id-token", now, now.plusSeconds(60), Map.of("sub", "fixture-user"));
        var user = new DefaultOidcUser(List.of(new SimpleGrantedAuthority("OIDC_USER")), idToken);
        var authentication = new OAuth2AuthenticationToken(user, user.getAuthorities(), "auth0");
        session.setAttribute(HttpSessionSecurityContextRepository.SPRING_SECURITY_CONTEXT_KEY,
                new SecurityContextImpl(authentication));
        return session;
    }

    @Configuration(proxyBeanMethods = false)
    @EnableWebMvc
    @EnableWebSecurity
    @Import({SecurityConfiguration.class, IdentityController.class})
    static class WebConfig {
        @Bean
        AuthProperties authProperties() {
            return new AuthProperties(List.of("fixture@example.test"), APP_URL);
        }

        @Bean
        InMemoryClientRegistrationRepository registrations() {
            var auth0 = ClientRegistration.withRegistrationId("auth0")
                    .clientId("fixture-client")
                    .clientSecret("fixture-secret")
                    .authorizationGrantType(AuthorizationGrantType.AUTHORIZATION_CODE)
                    .redirectUri(APP_URL + "/login/oauth2/code/auth0")
                    .scope("openid")
                    .authorizationUri(ISSUER + "/authorize")
                    .tokenUri(ISSUER + "/oauth/token")
                    .providerConfigurationMetadata(Map.of("end_session_endpoint", LOGOUT_ENDPOINT))
                    .build();
            return new InMemoryClientRegistrationRepository(auth0);
        }

        @Bean
        OidcApplicationUserService oidcUsers() {
            return mock(OidcApplicationUserService.class);
        }

        @Bean
        CurrentUserProvider currentUser() {
            var provider = mock(CurrentUserProvider.class);
            when(provider.current()).thenReturn(new CurrentUser(USER_ID, "fixture@example.test", "Fixture User"));
            return provider;
        }
    }
}
