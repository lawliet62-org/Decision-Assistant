package com.decisionassistant.ai;

import com.decisionassistant.common.InvalidDecisionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AiDataPolicyTest {

    private static AiDataPolicy policy(String provider) {
        return new AiDataPolicy(new AiProperties(false, provider, "fixture-model", Duration.ofSeconds(30)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"gemini", "GEMINI", "Gemini"})
    void requiresSensitiveDataAcknowledgementForGemini(String provider) {
        var policy = policy(provider);

        assertThat(policy.requiresSensitiveDataAcknowledgement()).isTrue();
        assertThatThrownBy(() -> policy.validateSensitiveDataAcknowledgement(false))
                .isInstanceOfSatisfying(InvalidDecisionException.class, exception -> assertThat(exception.violations())
                        .singleElement().asString().contains("Gemini API", "민감한 개인정보"));
        assertThatCode(() -> policy.validateSensitiveDataAcknowledgement(true)).doesNotThrowAnyException();
    }

    @Test
    void doesNotRequireSensitiveDataAcknowledgementForOpenAi() {
        var policy = policy("openai");

        assertThat(policy.requiresSensitiveDataAcknowledgement()).isFalse();
        assertThatCode(() -> policy.validateSensitiveDataAcknowledgement(false)).doesNotThrowAnyException();
        assertThatCode(() -> policy.validateSensitiveDataAcknowledgement(true)).doesNotThrowAnyException();
    }

    @Test
    void geminiNoticeWarnsAboutProviderTrainingUseAndForbiddenPersonalData() {
        var notice = policy("gemini").dataNotice();

        assertThat(notice).contains("Gemini", "제품 개선", "개인 식별", "금융", "건강");
    }

    @Test
    void otherProviderNoticeListsTransmittedDecisionContent() {
        var notice = policy("openai").dataNotice();

        assertThat(notice).contains("context", "source text", "외부 provider").doesNotContain("Gemini");
    }
}
