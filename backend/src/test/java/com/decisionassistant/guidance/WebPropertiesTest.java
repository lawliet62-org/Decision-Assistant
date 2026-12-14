package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class WebPropertiesTest {
    @ParameterizedTest
    @CsvSource(value = {
            "true,fc-key,true",
            "false,fc-key,false",
            "true,NULL,false",
            "true,'',false",
            "true,'   ',false",
            "true,disabled,false"}, nullValues = "NULL")
    void configuredRequiresEnabledFlagAndARealKey(boolean enabled, String key, boolean expected) {
        assertThat(new WebProperties(enabled, "https://api.example", key, Duration.ofSeconds(1)).configured()).isEqualTo(expected);
    }

    @Test
    void toStringNeverContainsTheApiKey() {
        var properties = new WebProperties(true, "https://api.example", "fc-secret-key-123", Duration.ofSeconds(1));
        assertThat(properties.toString()).doesNotContain("fc-secret-key-123").contains("apiKey=[REDACTED]");
    }

    @Test
    void exceptionMessagesAreFixedPerReason() {
        var invalid = new WebEvidenceException(WebEvidenceException.Reason.RESPONSE_INVALID);
        var rejected = new WebEvidenceException(WebEvidenceException.Reason.REJECTED);
        assertThat(invalid.reason()).isEqualTo(WebEvidenceException.Reason.RESPONSE_INVALID);
        assertThat(invalid.getMessage()).isEqualTo("웹 수집 응답 형식이 올바르지 않습니다.");
        assertThat(rejected.reason()).isEqualTo(WebEvidenceException.Reason.REJECTED);
        assertThat(rejected.getMessage()).isEqualTo("웹 수집 요청이 거절되었습니다.");
        assertThat(invalid.getCause()).isNull();
    }
}
