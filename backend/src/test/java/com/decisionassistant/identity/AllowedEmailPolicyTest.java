package com.decisionassistant.identity;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.mock.env.MockEnvironment;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** BR-AUTH-01: 배포의 exact-email allowlist에 포함된 주소만 허용한다. */
class AllowedEmailPolicyTest {

    private static AllowedEmailPolicy policy(String profile, String... emails) {
        var environment = new MockEnvironment();
        if (profile != null) {
            environment.setActiveProfiles(profile);
        }
        return new AllowedEmailPolicy(new AuthProperties(Arrays.asList(emails), "https://app.example.test"), environment);
    }

    @ParameterizedTest
    @ValueSource(strings = {"person@example.com", "Person@Example.COM", "  person@example.com\t", "PERSON@EXAMPLE.COM "})
    void matchesIgnoringCaseAndSurroundingWhitespace(String email) {
        var allowed = policy("oidc", "  Person@Example.com ");

        assertThat(allowed.allows(email)).isTrue();
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "other@example.com",
            "person@sub.example.com",
            "person+alias@example.com",
            "xperson@example.com",
            "person@example.com.evil.test",
            "person@example.co",
            "person",
            "example.com",
            "@example.com",
            "person@example.com,other@example.com"})
    void requiresAnExactAddressMatch(String email) {
        var allowed = policy("oidc", "person@example.com");

        assertThat(allowed.allows(email)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"example.com", "@example.com", "*@example.com", "*"})
    void domainOrWildcardEntriesDoNotAllowAddressesInThatDomain(String entry) {
        var allowed = policy("oidc", entry);

        assertThat(allowed.allows("person@example.com")).isFalse();
    }

    @ParameterizedTest
    @NullAndEmptySource
    @ValueSource(strings = {"   ", "\t"})
    void missingEmailIsNeverAllowedEvenWhenTheListContainsBlankEntries(String email) {
        var allowed = policy("oidc", "person@example.com", "", "   ");

        assertThat(allowed.allows(email)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"oidc", "default"})
    void deployedProfilesRefuseToStartWithoutAnyAllowedEmail(String profile) {
        assertThatThrownBy(() -> policy(profile.equals("default") ? null : profile))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("DECISION_ASSISTANT_ALLOWED_EMAILS");
        assertThatThrownBy(() -> policy(profile.equals("default") ? null : profile, "", "  "))
                .isInstanceOf(IllegalStateException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"local", "test"})
    void developmentProfilesMayStartWithAnEmptyListThatAllowsNobody(String profile) {
        var allowed = policy(profile);

        assertThat(allowed.allows("person@example.com")).isFalse();
        assertThat(allowed.allows(null)).isFalse();
        assertThat(allowed.allows("")).isFalse();
    }

    @Test
    void nullListFromConfigurationIsTreatedAsEmpty() {
        var environment = new MockEnvironment();
        environment.setActiveProfiles("oidc");

        assertThatThrownBy(() -> new AllowedEmailPolicy(new AuthProperties(null, "https://app.example.test"), environment))
                .isInstanceOf(IllegalStateException.class);
        assertThat(new AuthProperties(null, null).allowedEmails()).isEqualTo(List.of());
    }

    @Test
    void normalizationDoesNotDependOnTheDefaultLocale() {
        var previous = Locale.getDefault();
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"));
            assertThat(AllowedEmailPolicy.normalize(" IVI@EXAMPLE.COM ")).isEqualTo("ivi@example.com");
            assertThat(policy("oidc", "ivi@example.com").allows("IVI@EXAMPLE.COM")).isTrue();
        } finally {
            Locale.setDefault(previous);
        }
    }
}
