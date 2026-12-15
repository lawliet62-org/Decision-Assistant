package com.decisionassistant.identity;

import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.client.registration.ClientRegistrationRepository;
import org.springframework.security.oauth2.client.oidc.web.logout.OidcClientInitiatedLogoutSuccessHandler;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationFailureHandler;
import org.springframework.security.web.authentication.SimpleUrlAuthenticationSuccessHandler;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfFilter;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.savedrequest.NullRequestCache;

@Configuration(proxyBeanMethods = false)
@Profile("!local & !test")
// web server가 없는 job mode에는 보호할 HTTP 경로와 HttpSecurity가 없다.
@ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
public class SecurityConfiguration {

    @Bean
    SecurityFilterChain applicationSecurity(HttpSecurity http,
                                            ClientRegistrationRepository registrations,
                                            OidcApplicationUserService oidcUsers,
                                            AuthProperties properties) throws Exception {
        var authorizationResolver = LoginRetryReauthentication.authorizationRequestResolver(
                registrations, "/oauth2/authorization");

        var logoutSuccessHandler = new OidcClientInitiatedLogoutSuccessHandler(registrations);
        logoutSuccessHandler.setPostLogoutRedirectUri(properties.publicBaseUrl() + "/login");

        var failureHandler = LoginRetryReauthentication.requireOnFailure(new SimpleUrlAuthenticationFailureHandler(
                properties.publicBaseUrl() + "/login?error=access_denied"));

        // 상대 경로 "/"는 forwarded header 처리 결과로 절대화된다. proxy가 host 없는 RFC 7239 Forwarded를 보내면
        // sidecar Host(localhost:8080)가 남으므로 요청과 무관한 공개 주소로 보낸다.
        var successHandler = new SimpleUrlAuthenticationSuccessHandler(properties.publicBaseUrl() + "/");

        configureCsrf(http, true);
        http
                // 페이지는 Next.js가 제공하므로 Spring이 로그인 뒤 되돌려 보낼 요청이 없다. 저장하면 server-side
                // 조회의 내부 주소(예: http://backend:8080/api/v1/me)로 redirect되므로 저장하지 않고
                // 항상 공개 주소의 "/"로 보낸다.
                .requestCache(cache -> cache.requestCache(new NullRequestCache()))
                .sessionManagement(session -> session
                        .addSessionAuthenticationStrategy(LoginRetryReauthentication.clearOnSuccess()))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/actuator/health", "/actuator/info", "/oauth2/**", "/login/**", "/error")
                        .permitAll()
                        // springdoc은 설정한 경로 외에 .yaml, /{group}, .yaml/{group}도 함께 제공한다.
                        .requestMatchers("/api/openapi*/**", "/swagger-ui/**").denyAll()
                        .anyRequest().authenticated())
                .oauth2Login(oauth -> oauth
                        .authorizationEndpoint(endpoint -> endpoint
                                .authorizationRequestResolver(authorizationResolver))
                        .userInfoEndpoint(userInfo -> userInfo.oidcUserService(oidcUsers))
                        .successHandler(successHandler)
                        .failureHandler(failureHandler))
                .logout(logout -> logout
                        .logoutUrl("/logout")
                        .logoutSuccessHandler(logoutSuccessHandler))
                .exceptionHandling(exceptions -> exceptions
                        .defaultAuthenticationEntryPointFor(
                                new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED),
                                request -> request.getRequestURI().startsWith("/api/")))
                .oauth2Client(Customizer.withDefaults());
        return http.build();
    }

    public static void configureCsrf(HttpSecurity http) throws Exception {
        configureCsrf(http, false);
    }

    public static void configureCsrf(HttpSecurity http, boolean secureCookie) throws Exception {
        var repository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        repository.setCookieName("XSRF-TOKEN");
        repository.setHeaderName("X-XSRF-TOKEN");
        repository.setCookieCustomizer(cookie -> cookie.path("/").sameSite("Lax").secure(secureCookie));
        http.csrf(csrf -> csrf
                        .csrfTokenRepository(repository)
                        .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler()))
                .addFilterAfter(new CsrfCookieFilter(), CsrfFilter.class);
    }
}
