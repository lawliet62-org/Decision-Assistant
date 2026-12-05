package com.decisionassistant.identity;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.TestingAuthenticationToken;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class LocalAuthenticationFilterTest {

    private final AppUserPrincipal principal =
            new AppUserPrincipal(UUID.fromString("00000000-0000-0000-0000-000000000001"), "local@example.test", "Local");

    @AfterEach
    void clearContext() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void authenticatesAnUnauthenticatedRequestAsTheFixedLocalUserAndContinues() throws Exception {
        var chain = new MockFilterChain();

        new LocalAuthenticationFilter(principal).doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(), chain);

        var authentication = SecurityContextHolder.getContext().getAuthentication();
        assertThat(authentication).isNotNull();
        assertThat(authentication.isAuthenticated()).isTrue();
        assertThat(authentication.getPrincipal()).isSameAs(principal);
        assertThat(authentication.getCredentials()).isNull();
        assertThat(authentication.getAuthorities()).extracting(GrantedAuthority::getAuthority).containsExactly("ROLE_USER");
        assertThat(chain.getRequest()).as("다음 filter로 진행한다").isNotNull();
    }

    @Test
    void keepsAnExistingAuthentication() throws Exception {
        var existing = new TestingAuthenticationToken("someone", null, "ROLE_OTHER");
        SecurityContextHolder.getContext().setAuthentication(existing);
        var chain = new MockFilterChain();

        new LocalAuthenticationFilter(principal).doFilter(new MockHttpServletRequest(), new MockHttpServletResponse(), chain);

        assertThat(SecurityContextHolder.getContext().getAuthentication()).isSameAs(existing);
        assertThat(chain.getRequest()).isNotNull();
    }
}
