package com.decisionassistant.decision;

import com.decisionassistant.common.InvalidDecisionException;
import com.decisionassistant.decision.DecisionTypes.ResolutionKind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * docs/domains/decision-comparison.md "완료 이유": 이유·대표 이유는 선택 사항이고, 이유 ID는 결과 kind의 템플릿에 속해야 하며
 * 중복될 수 없고, 대표 이유는 선택 목록 안에 있어야 한다.
 */
class DecisionReasonsTest {
    private static final String MESSAGE = "결과에 맞는 이유와 선택한 대표 이유를 지정하세요.";

    @ParameterizedTest
    @EnumSource(ResolutionKind.class)
    void reasonsAreOptional(ResolutionKind kind) {
        assertThat(DecisionReasons.validate(kind, null, null)).isEmpty();
        assertThat(DecisionReasons.validate(kind, List.of(), null)).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({
            "CHOSEN, budget, features",
            "DEFERRED, information, wait_price",
            "ABANDONED, expensive, keep_current"})
    void reasonsOfTheSameKindWithPrimaryInsideSelectionAreAccepted(ResolutionKind kind, String first, String second) {
        assertThat(DecisionReasons.validate(kind, List.of(first, second), second)).containsExactly(first, second);
        assertThat(DecisionReasons.validate(kind, List.of(first, second), null)).containsExactly(first, second);
    }

    @Test
    void allFourReasonsOfAKindAreAccepted() {
        var all = ids(ResolutionKind.CHOSEN);
        assertThat(all).hasSize(4);
        assertThat(DecisionReasons.validate(ResolutionKind.CHOSEN, all, all.getLast())).isEqualTo(all);
    }

    @Test
    void returnedListIsAnIndependentReadOnlyCopy() {
        var input = new ArrayList<>(List.of("budget"));

        var result = DecisionReasons.validate(ResolutionKind.CHOSEN, input, "budget");
        input.add("features");

        assertThat(result).containsExactly("budget");
        assertThatThrownBy(() -> result.add("features")).isInstanceOf(UnsupportedOperationException.class);
    }

    @ParameterizedTest
    @CsvSource({
            "CHOSEN, information", "CHOSEN, expensive",
            "DEFERRED, budget", "DEFERRED, no_match",
            "ABANDONED, features", "ABANDONED, later"})
    void reasonOfAnotherKindIsRejected(ResolutionKind kind, String foreign) {
        assertThatThrownBy(() -> DecisionReasons.validate(kind, List.of(foreign), null))
                .isInstanceOf(InvalidDecisionException.class)
                .satisfies(error -> assertThat(((InvalidDecisionException) error).violations()).containsExactly(MESSAGE));
    }

    @Test
    void unknownReasonIsRejected() {
        assertThatThrownBy(() -> DecisionReasons.validate(ResolutionKind.CHOSEN, List.of("budget", "cheap"), null))
                .isInstanceOf(InvalidDecisionException.class);
    }

    @Test
    void duplicateReasonIsRejected() {
        assertThatThrownBy(() -> DecisionReasons.validate(ResolutionKind.CHOSEN, List.of("budget", "budget"), "budget"))
                .isInstanceOf(InvalidDecisionException.class);
    }

    @Test
    void primaryOutsideSelectionIsRejected() {
        assertThatThrownBy(() -> DecisionReasons.validate(ResolutionKind.CHOSEN, List.of("budget"), "features"))
                .isInstanceOf(InvalidDecisionException.class);
        assertThatThrownBy(() -> DecisionReasons.validate(ResolutionKind.CHOSEN, null, "budget"))
                .isInstanceOf(InvalidDecisionException.class);
        assertThatThrownBy(() -> DecisionReasons.validate(ResolutionKind.DEFERRED, List.of(), "information"))
                .isInstanceOf(InvalidDecisionException.class);
    }

    @Test
    void templateIdsAreUniqueAndEveryKindHasReasons() {
        var templates = DecisionReasons.templates();

        assertThat(templates).extracting(DecisionReasons.Reason::id).doesNotHaveDuplicates();
        assertThat(templates).allSatisfy(reason -> assertThat(reason.label()).isNotBlank());
        Arrays.stream(ResolutionKind.values()).forEach(kind -> assertThat(ids(kind)).isNotEmpty());
    }

    private static List<String> ids(ResolutionKind kind) {
        return DecisionReasons.templates().stream().filter(reason -> reason.kind() == kind)
                .map(DecisionReasons.Reason::id).toList();
    }
}
