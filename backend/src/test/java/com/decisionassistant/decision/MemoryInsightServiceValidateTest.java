package com.decisionassistant.decision;

import com.decisionassistant.common.InvalidDecisionException;
import com.decisionassistant.decision.MemoryInsightContracts.Insight;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** 외부 AI 해석 결과의 형식 경계(docs/domains/history-reuse.md 결과 검증·저장, prompt의 600자·조건 4개)를 검증한다. */
class MemoryInsightServiceValidateTest {
    private static final String MAX = "가".repeat(600);
    private static final String OVER = "가".repeat(601);

    private static Insight insight(String summary, String relevance, List<String> conditions, String uncertainty) {
        return new Insight(summary, relevance, conditions, uncertainty);
    }

    @Test
    void acceptsFieldsAtTheLengthAndCountLimits() {
        assertThatCode(() -> MemoryInsightService.validate(insight(MAX, MAX, List.of(MAX, "조건", "조건", "조건"), MAX)))
                .doesNotThrowAnyException();
        assertThatCode(() -> MemoryInsightService.validate(insight("요약", "관련", List.of("조건"), "불확실"))).doesNotThrowAnyException();
    }

    static Stream<Arguments> malformed() {
        var conditions = List.of("조건");
        return Stream.of(
                Arguments.of("summary null", insight(null, "관련", conditions, "불확실")),
                Arguments.of("summary 공백", insight(" \t", "관련", conditions, "불확실")),
                Arguments.of("summary 601자", insight(OVER, "관련", conditions, "불확실")),
                Arguments.of("relevance null", insight("요약", null, conditions, "불확실")),
                Arguments.of("relevance 빈 값", insight("요약", "", conditions, "불확실")),
                Arguments.of("relevance 601자", insight("요약", OVER, conditions, "불확실")),
                Arguments.of("uncertainty null", insight("요약", "관련", conditions, null)),
                Arguments.of("uncertainty 공백", insight("요약", "관련", conditions, "  ")),
                Arguments.of("uncertainty 601자", insight("요약", "관련", conditions, OVER)),
                Arguments.of("conditions null", insight("요약", "관련", null, "불확실")),
                Arguments.of("conditions 5개", insight("요약", "관련", List.of("1", "2", "3", "4", "5"), "불확실")),
                Arguments.of("조건 원소 공백", insight("요약", "관련", List.of("조건", " "), "불확실")),
                Arguments.of("조건 원소 null", insight("요약", "관련", new ArrayList<>(Arrays.asList("조건", null)), "불확실")),
                Arguments.of("조건 원소 601자", insight("요약", "관련", List.of(OVER), "불확실")));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("malformed")
    void rejectsMalformedOutputWithoutExposingIt(String label, Insight value) {
        assertThatThrownBy(() -> MemoryInsightService.validate(value))
                .isInstanceOfSatisfying(InvalidDecisionException.class, error -> assertThat(error.violations())
                        .containsExactly("AI 요약 형식이 올바르지 않습니다. 원문 기록을 참고하세요."));
    }

    @Test
    void rejectsMissingResult() {
        assertThatThrownBy(() -> MemoryInsightService.validate(null)).isInstanceOf(InvalidDecisionException.class);
    }
}
