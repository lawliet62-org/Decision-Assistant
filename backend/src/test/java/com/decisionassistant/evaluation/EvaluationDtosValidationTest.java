package com.decisionassistant.evaluation;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * 요청 수준의 명시적 AI 전송 동의(BR-AI-01)는 EvaluationController의 {@code @Valid}와
 * 이 DTO 제약으로만 강제된다. 제약이 빠지거나 항상 통과하는 회귀를 막는다.
 */
class EvaluationDtosValidationTest {

    private static ValidatorFactory factory;
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    @Test
    void llmEvaluationWithoutConsentIsRejected() {
        var request = new EvaluationDtos.CreateEvaluationRequest(1L, true, false, null);

        Set<ConstraintViolation<EvaluationDtos.CreateEvaluationRequest>> violations = validator.validate(request);

        assertThat(violations)
                .extracting(ConstraintViolation::getMessage)
                .containsExactly("LLM 평가를 요청할 때는 aiConsent가 필요합니다.");
        assertThat(violations)
                .extracting(violation -> violation.getPropertyPath().toString())
                .containsExactly("consentValid");
    }

    @Test
    void llmEvaluationWithConsentIsAccepted() {
        var request = new EvaluationDtos.CreateEvaluationRequest(1L, true, true, null);

        assertThat(validator.validate(request)).isEmpty();
    }

    @Test
    void algorithmOnlyEvaluationDoesNotRequireConsent() {
        assertThat(validator.validate(new EvaluationDtos.CreateEvaluationRequest(1L, false, false, null))).isEmpty();
        assertThat(validator.validate(new EvaluationDtos.CreateEvaluationRequest(1L, false, true, null))).isEmpty();
    }

    @Test
    void llmRetryWithoutConsentIsRejected() {
        var request = new EvaluationDtos.RetryLlmRequest(false, true);

        Set<ConstraintViolation<EvaluationDtos.RetryLlmRequest>> violations = validator.validate(request);

        assertThat(violations)
                .extracting(ConstraintViolation::getMessage)
                .containsExactly("AI 전송 동의가 필요합니다.");
        assertThat(violations)
                .extracting(violation -> violation.getPropertyPath().toString())
                .containsExactly("aiConsent");
    }

    @Test
    void llmRetryWithConsentIsAccepted() {
        assertThat(validator.validate(new EvaluationDtos.RetryLlmRequest(true, null))).isEmpty();
    }
}
