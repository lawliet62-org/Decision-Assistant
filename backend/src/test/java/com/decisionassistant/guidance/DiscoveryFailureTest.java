package com.decisionassistant.guidance;

import com.decisionassistant.ai.AiInvocationException;
import com.decisionassistant.lookup.LookupException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.converter.HttpMessageConversionException;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.ResourceAccessException;
import java.net.SocketTimeoutException;
import java.util.concurrent.TimeoutException;
import static org.assertj.core.api.Assertions.*;
import static com.decisionassistant.guidance.DiscoveryFailure.*;

class DiscoveryFailureTest {
    @Test void wrappedFailuresAreClassifiedByStageAndCauseInsteadOfMessage() {
        var conversion = new HttpMessageConversionException("fixture-private-response", new IllegalArgumentException("fixture-secret"));
        var ai = new AiInvocationException("provider returned fixture-secret", conversion);
        assertThat(classify(Stage.COLLECTION, conversion).code()).isEqualTo(Code.COLLECTION_RESPONSE_INVALID);
        assertThat(classify(Stage.AI, ai).code()).isEqualTo(Code.AI_RESPONSE_INVALID);
        assertThat(classify(Stage.AI, new AiInvocationException("timed out", new TimeoutException())).code()).isEqualTo(Code.AI_TIMEOUT);
        assertThat(classify(Stage.COLLECTION, new ResourceAccessException("url with secret", new SocketTimeoutException())).code()).isEqualTo(Code.COLLECTION_TIMEOUT);
        assertThat(classify(Stage.AI, new IllegalStateException("timeout JSON fixture-secret")).code()).isEqualTo(Code.AI_FAILED);
        assertThat(rootCauseType(ai)).isEqualTo("IllegalArgumentException");
        for (var stage : Stage.values()) assertThat(classify(stage, ai).message()).doesNotContain("fixture-secret", "fixture-private-response");
    }

    @Test void quotaAndBurstLimitsRemainDistinctAndHttpStatusIsSafeMetadata() {
        assertThat(classify(Stage.SEARCH, new LookupException(429, "SEARCH_MONTHLY_LIMIT", "private")).code()).isEqualTo(Code.SEARCH_MONTHLY_LIMIT);
        assertThat(classify(Stage.SEARCH, new LookupException(429, "SEARCH_RATE_LIMIT", "private")).code()).isEqualTo(Code.SEARCH_BUSY);
        assertThat(classify(Stage.SEARCH, new LookupException(504, "SEARCH_TIMEOUT", "private")).code()).isEqualTo(Code.SEARCH_TIMEOUT);
        var http = new HttpClientErrorException(HttpStatus.UNAUTHORIZED, "fixture-secret");
        assertThat(httpStatus(new IllegalStateException("wrapped", http))).isEqualTo(401);
        assertThat(classify(Stage.COLLECTION, http).message()).doesNotContain("fixture-secret");
    }

    static java.util.stream.Stream<org.junit.jupiter.params.provider.Arguments> classifications() {
        var timeout = new TimeoutException();
        var httpTimeout = new java.net.http.HttpTimeoutException("fixture");
        var jackson = jacksonFailure();
        var unknownType = org.mockito.Mockito.mock(org.springframework.web.client.UnknownContentTypeException.class);
        var invalidWeb = new WebEvidenceException(WebEvidenceException.Reason.RESPONSE_INVALID);
        var rejectedWeb = new WebEvidenceException(WebEvidenceException.Reason.REJECTED);
        var invalidAndTimeout = new IllegalStateException("wrapped", new HttpMessageConversionException("x", new TimeoutException()));
        return java.util.stream.Stream.of(
                org.junit.jupiter.params.provider.Arguments.of(Stage.CONFIGURATION, timeout, Code.CONFIGURATION_UNAVAILABLE),
                org.junit.jupiter.params.provider.Arguments.of(Stage.CONFIGURATION, new LookupException(429, "SEARCH_MONTHLY_LIMIT", "x"), Code.CONFIGURATION_UNAVAILABLE),
                org.junit.jupiter.params.provider.Arguments.of(Stage.SEARCH, new IllegalStateException("x", new LookupException(429, "SEARCH_BUSY", "x")), Code.SEARCH_BUSY),
                org.junit.jupiter.params.provider.Arguments.of(Stage.SEARCH, new LookupException(503, "SEARCH_DISABLED", "x"), Code.SEARCH_FAILED),
                org.junit.jupiter.params.provider.Arguments.of(Stage.SEARCH, (Throwable) new LookupException(504, "SEARCH_FAILED", "x").initCause(new TimeoutException()), Code.SEARCH_FAILED),
                org.junit.jupiter.params.provider.Arguments.of(Stage.SEARCH, new ResourceAccessException("x", new SocketTimeoutException()), Code.SEARCH_TIMEOUT),
                org.junit.jupiter.params.provider.Arguments.of(Stage.SEARCH, new IllegalStateException("timeout"), Code.SEARCH_FAILED),
                org.junit.jupiter.params.provider.Arguments.of(Stage.COLLECTION, httpTimeout, Code.COLLECTION_TIMEOUT),
                org.junit.jupiter.params.provider.Arguments.of(Stage.COLLECTION, jackson, Code.COLLECTION_RESPONSE_INVALID),
                org.junit.jupiter.params.provider.Arguments.of(Stage.COLLECTION, unknownType, Code.COLLECTION_RESPONSE_INVALID),
                org.junit.jupiter.params.provider.Arguments.of(Stage.COLLECTION, invalidWeb, Code.COLLECTION_RESPONSE_INVALID),
                org.junit.jupiter.params.provider.Arguments.of(Stage.COLLECTION, rejectedWeb, Code.COLLECTION_FAILED),
                org.junit.jupiter.params.provider.Arguments.of(Stage.COLLECTION, invalidAndTimeout, Code.COLLECTION_RESPONSE_INVALID),
                org.junit.jupiter.params.provider.Arguments.of(Stage.AI, invalidAndTimeout, Code.AI_RESPONSE_INVALID),
                org.junit.jupiter.params.provider.Arguments.of(Stage.AI, httpTimeout, Code.AI_TIMEOUT),
                org.junit.jupiter.params.provider.Arguments.of(Stage.AI, rejectedWeb, Code.AI_FAILED),
                org.junit.jupiter.params.provider.Arguments.of(Stage.VALIDATION, invalidAndTimeout, Code.EVIDENCE_INSUFFICIENT),
                org.junit.jupiter.params.provider.Arguments.of(Stage.PERSISTENCE, timeout, Code.PERSISTENCE_FAILED),
                org.junit.jupiter.params.provider.Arguments.of(Stage.PERSISTENCE, null, Code.PERSISTENCE_FAILED));
    }

    @org.junit.jupiter.params.ParameterizedTest @org.junit.jupiter.params.provider.MethodSource("classifications")
    void eachStageMapsCauseChainToItsOwnUserFacingCode(Stage stage, Throwable error, Code expected) {
        var failure = classify(stage, error);
        assertThat(failure.stage()).isEqualTo(stage);
        assertThat(failure.code()).isEqualTo(expected);
        assertThat(failure.message()).isEqualTo(expected.message());
    }

    @Test void userFacingMessagesAreDistinctPerCodeAndNeverEmpty() {
        var messages = java.util.Arrays.stream(Code.values()).map(Code::message).toList();
        assertThat(messages).doesNotHaveDuplicates().allSatisfy(message -> assertThat(message).isNotBlank());
        assertThat(Code.SEARCH_MONTHLY_LIMIT.message()).contains("한도");
        assertThat(Code.PERSISTENCE_FAILED.message()).contains("저장하지 못했습니다");
    }

    @Test void diagnosticMetadataIsNullSafeAndStopsOnCyclicCauses() {
        assertThat(rootCauseType(null)).isEqualTo("none");
        assertThat(httpStatus(null)).isNull();
        assertThat(httpStatus(new IllegalStateException("no http"))).isNull();
        var first = new IllegalStateException("first");
        var second = new IllegalArgumentException("second", first);
        first.initCause(second);
        assertThat(rootCauseType(first)).isEqualTo("IllegalArgumentException");
        assertThat(classify(Stage.AI, first).code()).isEqualTo(Code.AI_FAILED);
    }

    private static Throwable jacksonFailure() {
        try {
            tools.jackson.databind.json.JsonMapper.builder().build().readTree("{");
            throw new AssertionError("JSON 오류가 발생해야 합니다.");
        } catch (tools.jackson.core.JacksonException expected) { return expected; }
    }
}
