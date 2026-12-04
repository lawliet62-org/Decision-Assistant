package com.decisionassistant.evaluation;

import com.decisionassistant.common.InvalidDecisionException;
import com.decisionassistant.decision.Criterion;
import com.decisionassistant.decision.Decision;
import com.decisionassistant.decision.DecisionContext;
import com.decisionassistant.decision.DecisionOption;
import com.decisionassistant.decision.DecisionTypes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;

import static com.decisionassistant.decision.DecisionTypes.ConstraintKind.BOOLEAN_REQUIRED;
import static com.decisionassistant.decision.DecisionTypes.ConstraintKind.MANUAL;
import static com.decisionassistant.decision.DecisionTypes.ConstraintKind.NUMERIC_MAX;
import static com.decisionassistant.decision.DecisionTypes.ConstraintKind.NUMERIC_MIN;
import static com.decisionassistant.decision.DecisionTypes.ConstraintStatus.FAIL;
import static com.decisionassistant.decision.DecisionTypes.ConstraintStatus.PASS;
import static com.decisionassistant.decision.DecisionTypes.ConstraintStatus.UNKNOWN;
import static com.decisionassistant.decision.DecisionTypes.CriterionKind.NUMERIC_UTILITY;
import static com.decisionassistant.decision.DecisionTypes.CriterionKind.RATING_1_TO_5;
import static com.decisionassistant.decision.DecisionTypes.PreferenceDirection.HIGHER_BETTER;
import static com.decisionassistant.decision.DecisionTypes.PreferenceDirection.LOWER_BETTER;
import static com.decisionassistant.decision.DecisionTypes.PreferenceDirection.NOT_APPLICABLE;
import static com.decisionassistant.decision.DecisionTypes.TemplateKey;
import static com.decisionassistant.decision.DecisionTypes.ValueCertainty.CONFIRMED;
import static com.decisionassistant.decision.DecisionTypes.ValueCertainty.ESTIMATED;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class SnapshotFactoryTest {

    private final SnapshotFactory factory = new SnapshotFactory();

    @Test
    void blocksEvaluationWhenAnActiveValueIsMissing() {
        var decision = new Decision(UUID.fromString("00000000-0000-0000-0000-000000000001"),
                "Laptop", TemplateKey.CUSTOM, "custom-v1", Instant.EPOCH);
        var optionA = decision.addOption(null, "A", null, null, null);
        decision.addOption(null, "B", null, null, null);
        var criterion = decision.addCriterion(null, "Fit", RATING_1_TO_5, NOT_APPLICABLE,
                BigDecimal.ONE, null, null, null, true);
        decision.addValue(null, optionA.id(), criterion.id(), null, 4, CONFIRMED, null, null);

        assertThatThrownBy(() -> factory.create(decision))
                .isInstanceOf(InvalidDecisionException.class)
                .hasMessageContaining("not ready")
                .satisfies(error -> assertThat(((InvalidDecisionException) error).violations())
                        .containsExactly("Option 'B'의 Criterion 'Fit' 값이 필요합니다."));
    }

    @ParameterizedTest(name = "options={0}")
    @ValueSource(ints = {0, 1, 6})
    void rejectsOptionCountsOutsideTwoToFive(int count) {
        var decision = ratedDecision(count);

        assertThat(violations(decision)).containsExactly("Option은 2~5개여야 합니다.");
    }

    @ParameterizedTest(name = "options={0}")
    @ValueSource(ints = {2, 5})
    void acceptsTwoAndFiveOptions(int count) {
        var snapshot = factory.create(ratedDecision(count));

        assertThat(snapshot.options()).hasSize(count);
    }

    @Test
    void requiresAtLeastOneActiveCriterion() {
        var decision = decision();
        var a = decision.addOption(null, "A", null, null, null);
        var b = decision.addOption(null, "B", null, null, null);
        var inactive = decision.addCriterion(null, "Old", RATING_1_TO_5, NOT_APPLICABLE, BigDecimal.ONE,
                null, null, null, false);
        decision.addValue(null, a.id(), inactive.id(), null, 3, CONFIRMED, null, null);
        decision.addValue(null, b.id(), inactive.id(), null, 3, CONFIRMED, null, null);

        assertThat(violations(decision)).containsExactly("활성 Criterion이 하나 이상 필요합니다.");
    }

    @Test
    void ignoresInactiveCriteriaForCompletenessAndExcludesThemFromTheSnapshot() {
        var decision = ratedDecision(2);
        decision.addCriterion(null, "Inactive", NUMERIC_UTILITY, HIGHER_BETTER, BigDecimal.ZERO,
                null, null, null, false);

        var snapshot = factory.create(decision);

        assertThat(snapshot.criteria()).extracting(DecisionSnapshot.CriterionSnapshot::name).containsExactly("Fit");
        assertThat(snapshot.options()).allSatisfy(option -> assertThat(option.values()).hasSize(1));
    }

    @ParameterizedTest(name = "weight={0}")
    @NullSource
    @ValueSource(strings = {"0", "0.0", "-1"})
    void rejectsNonPositiveOrMissingWeights(String weight) {
        var decision = decision();
        var a = decision.addOption(null, "A", null, null, null);
        var b = decision.addOption(null, "B", null, null, null);
        var fit = decision.addCriterion(null, "Fit", RATING_1_TO_5, NOT_APPLICABLE,
                weight == null ? null : new BigDecimal(weight), null, null, null, true);
        decision.addValue(null, a.id(), fit.id(), null, 3, CONFIRMED, null, null);
        decision.addValue(null, b.id(), fit.id(), null, 3, CONFIRMED, null, null);

        assertThat(violations(decision)).containsExactly("Criterion 'Fit'의 weight는 0보다 커야 합니다.");
    }

    @Test
    void acceptsASmallPositiveWeight() {
        var decision = decision();
        var a = decision.addOption(null, "A", null, null, null);
        var b = decision.addOption(null, "B", null, null, null);
        var fit = decision.addCriterion(null, "Fit", RATING_1_TO_5, NOT_APPLICABLE,
                new BigDecimal("0.01"), null, null, null, true);
        decision.addValue(null, a.id(), fit.id(), null, 3, CONFIRMED, null, null);
        decision.addValue(null, b.id(), fit.id(), null, 3, CONFIRMED, null, null);

        assertThat(factory.create(decision).criteria().getFirst().weight()).isEqualByComparingTo("0.01");
    }

    @ParameterizedTest(name = "worst={0} best={1}")
    @CsvSource(value = {"null, 100", "0, null", "null, null", "50, 50", "50, 50.00"}, nullValues = "null")
    void requiresDistinctNumericAnchors(BigDecimal worst, BigDecimal best) {
        var decision = numericDecision(HIGHER_BETTER, worst, best, BigDecimal.TEN, BigDecimal.TEN);

        assertThat(violations(decision))
                .containsExactly("Numeric Criterion 'Battery'에는 서로 다른 worst/best anchor가 필요합니다.");
    }

    @ParameterizedTest(name = "{0} worst={1} best={2}")
    @CsvSource({"HIGHER_BETTER, 100, 0", "LOWER_BETTER, 0, 100"})
    void rejectsAnchorsThatContradictTheDirection(DecisionTypes.PreferenceDirection direction,
                                                  BigDecimal worst, BigDecimal best) {
        var decision = numericDecision(direction, worst, best, BigDecimal.TEN, BigDecimal.TEN);

        assertThat(violations(decision))
                .containsExactly("Criterion 'Battery'의 worst/best anchor가 선호 방향과 반대입니다.");
    }

    @ParameterizedTest(name = "{0} worst={1} best={2}")
    @CsvSource({"HIGHER_BETTER, 0, 100", "LOWER_BETTER, 100, 0"})
    void acceptsAnchorsThatMatchTheDirection(DecisionTypes.PreferenceDirection direction,
                                             BigDecimal worst, BigDecimal best) {
        var snapshot = factory.create(numericDecision(direction, worst, best, BigDecimal.TEN, BigDecimal.TEN));

        var criterion = snapshot.criteria().getFirst();
        assertThat(criterion.direction()).isEqualTo(direction);
        assertThat(criterion.worstAnchor()).isEqualByComparingTo(worst);
        assertThat(criterion.bestAnchor()).isEqualByComparingTo(best);
        assertThat(criterion.unit()).isEqualTo("h");
    }

    @Test
    void requiresNumericValuesForNumericCriteria() {
        var decision = numericDecision(HIGHER_BETTER, BigDecimal.ZERO, BigDecimal.TEN, null, BigDecimal.ONE);

        assertThat(violations(decision)).containsExactly("Option 'A'의 'Battery'에는 numericValue가 필요합니다.");
    }

    @ParameterizedTest(name = "rating={0}")
    @NullSource
    @ValueSource(ints = {0, 6, -1})
    void rejectsRatingsOutsideOneToFive(Integer rating) {
        var decision = decision();
        var a = decision.addOption(null, "A", null, null, null);
        var b = decision.addOption(null, "B", null, null, null);
        var fit = decision.addCriterion(null, "Fit", RATING_1_TO_5, NOT_APPLICABLE, BigDecimal.ONE,
                null, null, null, true);
        decision.addValue(null, a.id(), fit.id(), BigDecimal.TEN, rating, CONFIRMED, null, null);
        decision.addValue(null, b.id(), fit.id(), null, 3, CONFIRMED, null, null);

        assertThat(violations(decision)).containsExactly("Option 'A'의 'Fit' rating은 1~5여야 합니다.");
    }

    @ParameterizedTest(name = "rating={0}")
    @ValueSource(ints = {1, 5})
    void acceptsBoundaryRatings(int rating) {
        var decision = decision();
        var a = decision.addOption(null, "A", null, null, null);
        var b = decision.addOption(null, "B", null, null, null);
        var fit = decision.addCriterion(null, "Fit", RATING_1_TO_5, NOT_APPLICABLE, BigDecimal.ONE,
                null, null, null, true);
        decision.addValue(null, a.id(), fit.id(), null, rating, CONFIRMED, null, null);
        decision.addValue(null, b.id(), fit.id(), null, 3, CONFIRMED, null, null);

        assertThat(factory.create(decision).options().getFirst().values().getFirst().rating()).isEqualTo(rating);
    }

    @ParameterizedTest(name = "{0} threshold=100 value={1} → {2}")
    @CsvSource({
            "NUMERIC_MIN, 100, PASS",
            "NUMERIC_MIN, 100.00, PASS",
            "NUMERIC_MIN, 99.99, FAIL",
            "NUMERIC_MIN, 150, PASS",
            "NUMERIC_MAX, 100, PASS",
            "NUMERIC_MAX, 100.00, PASS",
            "NUMERIC_MAX, 100.01, FAIL",
            "NUMERIC_MAX, 50, PASS"
    })
    void computesNumericConstraintStatusIncludingTheThresholdItself(
            DecisionTypes.ConstraintKind kind, BigDecimal value, DecisionTypes.ConstraintStatus expected) {
        // 다른 Option은 어떤 종류든 PASS가 되도록 threshold와 같은 값을 쓴다.
        var decision = numericDecision(HIGHER_BETTER, BigDecimal.ZERO, BigDecimal.valueOf(200), value,
                BigDecimal.valueOf(100));
        var battery = decision.criteria().getFirst();
        var a = decision.options().getFirst();
        var b = decision.options().getLast();
        decision.addConstraint(null, "Limit", kind, battery.id(), BigDecimal.valueOf(100), "h", null, true);

        var snapshot = factory.create(decision);

        var statuses = snapshot.constraints().getFirst().optionStatuses();
        assertThat(statuses.get(a.id())).isEqualTo(expected);
        assertThat(statuses.get(b.id())).isEqualTo(PASS);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = DecisionTypes.ConstraintKind.class, names = {"NUMERIC_MIN", "NUMERIC_MAX"})
    void treatsAMissingNumericValueAsUnknownAndBlocksEvaluation(DecisionTypes.ConstraintKind kind) {
        var decision = ratedDecision(2);
        var other = decision.addCriterion(null, "Weight", NUMERIC_UTILITY, LOWER_BETTER, BigDecimal.ONE,
                BigDecimal.TEN, BigDecimal.ONE, "kg", false);
        decision.addConstraint(null, "Limit", kind, other.id(), BigDecimal.valueOf(5), "kg", null, true);

        assertThat(violations(decision)).containsExactly(
                "Option 'A'의 Constraint 'Limit' 상태를 확인해야 합니다.",
                "Option 'B'의 Constraint 'Limit' 상태를 확인해야 합니다.");
    }

    @Test
    void requiresCriterionAndThresholdForNumericConstraints() {
        var decision = ratedDecision(2);
        var fit = decision.criteria().getFirst();
        decision.addConstraint(null, "No threshold", NUMERIC_MAX, fit.id(), null, null, null, true);
        decision.addConstraint(null, "No criterion", NUMERIC_MIN, null, BigDecimal.ONE, null, null, true);

        assertThat(violations(decision)).contains(
                "Numeric Constraint 'No threshold'에는 criterion과 threshold가 필요합니다.",
                "Numeric Constraint 'No criterion'에는 criterion과 threshold가 필요합니다.");
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = DecisionTypes.ConstraintKind.class, names = {"MANUAL", "BOOLEAN_REQUIRED"})
    void usesRecordedResultsForManualAndBooleanConstraints(DecisionTypes.ConstraintKind kind) {
        var decision = ratedDecision(2);
        var a = decision.options().getFirst();
        var b = decision.options().getLast();
        var constraint = decision.addConstraint(null, "Ports", kind, null, null, null, null, true);
        decision.addConstraintResult(null, a.id(), constraint.id(), FAIL, null);
        decision.addConstraintResult(null, b.id(), constraint.id(), PASS, null);

        var snapshot = factory.create(decision);

        var constraintSnapshot = snapshot.constraints().getFirst();
        assertThat(constraintSnapshot.kind()).isEqualTo(kind);
        assertThat(constraintSnapshot.optionStatuses()).containsEntry(a.id(), FAIL).containsEntry(b.id(), PASS);
    }

    @Test
    void blocksEvaluationWhenAManualResultIsMissingOrUnknown() {
        var decision = ratedDecision(2);
        var a = decision.options().getFirst();
        var constraint = decision.addConstraint(null, "Ports", MANUAL, null, null, null, null, true);
        decision.addConstraintResult(null, a.id(), constraint.id(), UNKNOWN, null);
        var bool = decision.addConstraint(null, "OS", BOOLEAN_REQUIRED, null, null, null, null, true);
        decision.addConstraintResult(null, a.id(), bool.id(), PASS, null);

        assertThat(violations(decision)).containsExactly(
                "Option 'A'의 Constraint 'Ports' 상태를 확인해야 합니다.",
                "Option 'B'의 Constraint 'Ports' 상태를 확인해야 합니다.",
                "Option 'B'의 Constraint 'OS' 상태를 확인해야 합니다.");
    }

    @Test
    void ignoresInactiveConstraintsEvenWhenTheirStatusIsUnknown() {
        var decision = ratedDecision(2);
        decision.addConstraint(null, "Optional", MANUAL, null, null, null, null, false);
        decision.addConstraint(null, "Optional budget", NUMERIC_MAX, null, null, null, null, false);

        assertThat(factory.create(decision).constraints()).isEmpty();
    }

    @Test
    void copiesDecisionMetadataAndValueProvenanceIntoTheSnapshot() {
        var decision = decision();
        decision.updateDraft("새 노트북", new DecisionContext("개발", BigDecimal.TEN, "KRW", "메모"), Instant.EPOCH);
        var a = decision.addOption(null, "A", null, null, null);
        var b = decision.addOption(null, "B", null, null, null);
        var fit = decision.addCriterion(null, "Fit", RATING_1_TO_5, NOT_APPLICABLE, BigDecimal.ONE,
                null, null, null, true);
        decision.addValue(null, a.id(), fit.id(), null, 4, ESTIMATED, "https://example.com/a", "리뷰 기준");
        decision.addValue(null, b.id(), fit.id(), null, 3, CONFIRMED, null, null);

        var snapshot = factory.create(decision);

        assertThat(snapshot.decisionId()).isEqualTo(decision.id());
        assertThat(snapshot.decisionVersion()).isEqualTo(decision.version());
        assertThat(snapshot.title()).isEqualTo("새 노트북");
        assertThat(snapshot.intendedUse()).isEqualTo("개발");
        assertThat(snapshot.notes()).isEqualTo("메모");
        assertThat(snapshot.options().getFirst().values()).containsExactly(new DecisionSnapshot.ValueSnapshot(
                fit.id(), null, 4, ESTIMATED, "https://example.com/a", "리뷰 기준"));
        assertThat(snapshot.criteria()).containsExactly(new DecisionSnapshot.CriterionSnapshot(
                fit.id(), "Fit", RATING_1_TO_5, NOT_APPLICABLE, BigDecimal.ONE, null, null, null));
    }

    @Test
    void reportsEveryViolationTogether() {
        var decision = decision();
        var a = decision.addOption(null, "A", null, null, null);
        var fit = decision.addCriterion(null, "Fit", RATING_1_TO_5, NOT_APPLICABLE, BigDecimal.ZERO,
                null, null, null, true);
        decision.addValue(null, a.id(), fit.id(), null, 9, CONFIRMED, null, null);

        assertThat(violations(decision)).containsExactly(
                "Option은 2~5개여야 합니다.",
                "Criterion 'Fit'의 weight는 0보다 커야 합니다.",
                "Option 'A'의 'Fit' rating은 1~5여야 합니다.");
    }

    @Test
    void keepsConstraintStatusesInOptionOrderSoTheSerializedSnapshotIsDeterministic() {
        var decision = ratedDecision(5);
        var constraint = decision.addConstraint(null, "Ports", MANUAL, null, null, null, null, true);
        // 결과는 Option의 역순으로 기록해 입력 순서와 무관하게 Option 순서를 따르는지 확인한다.
        var reversed = new ArrayList<>(decision.options());
        java.util.Collections.reverse(reversed);
        reversed.forEach(option -> decision.addConstraintResult(null, option.id(), constraint.id(), PASS, null));

        var snapshot = factory.create(decision);

        assertThat(snapshot.constraints().getFirst().optionStatuses().keySet())
                .containsExactlyElementsOf(decision.options().stream().map(DecisionOption::id).toList());
    }

    private List<String> violations(Decision decision) {
        try {
            factory.create(decision);
        } catch (InvalidDecisionException exception) {
            return exception.violations();
        }
        throw new AssertionError("InvalidDecisionException이 발생해야 합니다.");
    }

    private Decision decision() {
        return new Decision(UUID.randomUUID(), "Laptop", TemplateKey.CUSTOM, "custom-v1", Instant.EPOCH);
    }

    private Decision ratedDecision(int optionCount) {
        var decision = decision();
        Criterion fit = decision.addCriterion(null, "Fit", RATING_1_TO_5, NOT_APPLICABLE, BigDecimal.ONE,
                null, null, null, true);
        IntStream.range(0, optionCount).forEach(index -> {
            var option = decision.addOption(null, String.valueOf((char) ('A' + index)), null, null, null);
            decision.addValue(null, option.id(), fit.id(), null, 3, CONFIRMED, null, null);
        });
        return decision;
    }

    private Decision numericDecision(DecisionTypes.PreferenceDirection direction, BigDecimal worst, BigDecimal best,
                                     BigDecimal valueA, BigDecimal valueB) {
        var decision = decision();
        var a = decision.addOption(null, "A", null, null, null);
        var b = decision.addOption(null, "B", null, null, null);
        var battery = decision.addCriterion(null, "Battery", NUMERIC_UTILITY, direction, BigDecimal.ONE,
                worst, best, "h", true);
        decision.addValue(null, a.id(), battery.id(), valueA, null, CONFIRMED, null, null);
        decision.addValue(null, b.id(), battery.id(), valueB, null, CONFIRMED, null, null);
        return decision;
    }
}
