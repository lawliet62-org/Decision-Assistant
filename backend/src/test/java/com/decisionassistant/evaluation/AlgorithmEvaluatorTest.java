package com.decisionassistant.evaluation;

import com.decisionassistant.decision.DecisionTypes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static com.decisionassistant.decision.DecisionTypes.ConstraintKind.MANUAL;
import static com.decisionassistant.decision.DecisionTypes.ConstraintStatus.FAIL;
import static com.decisionassistant.decision.DecisionTypes.ConstraintStatus.PASS;
import static com.decisionassistant.decision.DecisionTypes.CriterionKind.NUMERIC_UTILITY;
import static com.decisionassistant.decision.DecisionTypes.CriterionKind.RATING_1_TO_5;
import static com.decisionassistant.decision.DecisionTypes.PreferenceDirection.LOWER_BETTER;
import static com.decisionassistant.decision.DecisionTypes.PreferenceDirection.NOT_APPLICABLE;
import static com.decisionassistant.decision.DecisionTypes.ValueCertainty.CONFIRMED;
import static com.decisionassistant.decision.DecisionTypes.ValueCertainty.ESTIMATED;
import static org.assertj.core.api.Assertions.assertThat;

class AlgorithmEvaluatorTest {

    private final AlgorithmEvaluator evaluator = new AlgorithmEvaluator();

    @Test
    void appliesConstraintsAnchorsWeightsAndEstimatedFlag() {
        var price = UUID.randomUUID();
        var fit = UUID.randomUUID();
        var optionA = UUID.randomUUID();
        var optionB = UUID.randomUUID();
        var constraint = UUID.randomUUID();
        var snapshot = new DecisionSnapshot(
                UUID.randomUUID(), 3, "Laptop", "Development", null,
                List.of(
                        new DecisionSnapshot.OptionSnapshot(optionA, "A", null, List.of(
                                new DecisionSnapshot.ValueSnapshot(price, BigDecimal.valueOf(1200), null, CONFIRMED, null, null),
                                new DecisionSnapshot.ValueSnapshot(fit, null, 4, ESTIMATED, null, null))),
                        new DecisionSnapshot.OptionSnapshot(optionB, "B", null, List.of(
                                new DecisionSnapshot.ValueSnapshot(price, BigDecimal.valueOf(1000), null, CONFIRMED, null, null),
                                new DecisionSnapshot.ValueSnapshot(fit, null, 5, CONFIRMED, null, null)))),
                List.of(
                        new DecisionSnapshot.CriterionSnapshot(price, "Price", NUMERIC_UTILITY, LOWER_BETTER,
                                BigDecimal.valueOf(2), BigDecimal.valueOf(2000), BigDecimal.valueOf(1000), "USD"),
                        new DecisionSnapshot.CriterionSnapshot(fit, "Fit", RATING_1_TO_5, NOT_APPLICABLE,
                                BigDecimal.ONE, null, null, null)),
                List.of(new DecisionSnapshot.ConstraintSnapshot(
                        constraint, "Compatibility", MANUAL, Map.of(optionA, PASS, optionB, FAIL))));

        var result = evaluator.evaluate(snapshot);

        // A: price (1200-2000)/(1000-2000)=0.8, fit (4-1)/4=0.75, (0.8*2 + 0.75*1)/3*100 = 78.333 → 78.33
        assertThat(result.recommendedOptionId()).isEqualTo(optionA);
        assertThat(result.options()).hasSize(2);
        var a = result.options().getFirst();
        assertThat(a.optionId()).isEqualTo(optionA);
        assertThat(a.feasible()).isTrue();
        assertThat(a.score()).isEqualByComparingTo("78.33");
        assertThat(a.usesEstimatedValues()).isTrue();
        assertThat(a.failedConstraints()).isEmpty();
        assertThat(a.contributions()).extracting(AlgorithmResult.Contribution::criterionName)
                .containsExactly("Price", "Fit");
        assertThat(a.contributions()).extracting(AlgorithmResult.Contribution::utility)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("0.80"), new BigDecimal("0.75"));
        assertThat(a.contributions()).extracting(AlgorithmResult.Contribution::weightedPoints)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("53.33"), new BigDecimal("25.00"));
        // B는 모든 utility가 1이라 점수가 더 높지만 FAIL이 있어 추천을 뒤집지 못한다(BR-EVAL-02).
        var b = result.options().getLast();
        assertThat(b.optionId()).isEqualTo(optionB);
        assertThat(b.score()).isEqualByComparingTo("100.00");
        assertThat(b.feasible()).isFalse();
        assertThat(b.usesEstimatedValues()).isFalse();
        assertThat(b.failedConstraints()).containsExactly("Compatibility");
    }

    @Test
    void clampsNumericUtilityOutsideAnchors() {
        var criterion = UUID.randomUUID();
        var low = UUID.randomUUID();
        var high = UUID.randomUUID();
        var snapshot = new DecisionSnapshot(
                UUID.randomUUID(), 0, "Test", null, null,
                List.of(
                        option(low, criterion, BigDecimal.valueOf(500)),
                        option(high, criterion, BigDecimal.valueOf(2500))),
                List.of(new DecisionSnapshot.CriterionSnapshot(
                        criterion, "Price", NUMERIC_UTILITY, LOWER_BETTER, BigDecimal.ONE,
                        BigDecimal.valueOf(2000), BigDecimal.valueOf(1000), "USD")),
                List.of());

        var result = evaluator.evaluate(snapshot);

        assertThat(result.options().getFirst().score()).isEqualByComparingTo("100.00");
        assertThat(result.options().getFirst().contributions().getFirst().utility()).isEqualByComparingTo("1.00");
        assertThat(result.options().getLast().score()).isEqualByComparingTo("0.00");
        assertThat(result.options().getLast().contributions().getFirst().utility()).isEqualByComparingTo("0.00");
    }

    @ParameterizedTest(name = "{0} worst={1} best={2} value={3} → utility {4}")
    @CsvSource({
            // HIGHER_BETTER: worst 4 < best 20
            "HIGHER_BETTER, 4, 20, 12, 0.50",
            "HIGHER_BETTER, 4, 20, 4, 0.00",
            "HIGHER_BETTER, 4, 20, 20, 1.00",
            "HIGHER_BETTER, 4, 20, 2, 0.00",
            "HIGHER_BETTER, 4, 20, 25, 1.00",
            "HIGHER_BETTER, 4, 20, -100, 0.00",
            // LOWER_BETTER: worst 3 > best 0.8
            "LOWER_BETTER, 3, 0.8, 1.9, 0.50",
            "LOWER_BETTER, 3, 0.8, 3, 0.00",
            "LOWER_BETTER, 3, 0.8, 0.8, 1.00",
            "LOWER_BETTER, 3, 0.8, 3.5, 0.00",
            "LOWER_BETTER, 3, 0.8, 0, 1.00"
    })
    void normalizesNumericValuesInBothDirectionsAndClampsOutsideAnchors(
            DecisionTypes.PreferenceDirection direction, BigDecimal worst, BigDecimal best,
            BigDecimal value, BigDecimal expectedUtility) {
        var criterion = UUID.randomUUID();
        var subject = UUID.randomUUID();
        var other = UUID.randomUUID();
        var snapshot = snapshot(
                List.of(option(subject, criterion, value), option(other, criterion, worst)),
                List.of(new DecisionSnapshot.CriterionSnapshot(
                        criterion, "Numeric", NUMERIC_UTILITY, direction, BigDecimal.ONE, worst, best, null)),
                List.of());

        var result = evaluator.evaluate(snapshot).options().getFirst();

        assertThat(result.contributions().getFirst().utility()).isEqualByComparingTo(expectedUtility);
        assertThat(result.score()).isEqualByComparingTo(expectedUtility.multiply(BigDecimal.valueOf(100)));
    }

    @ParameterizedTest(name = "rating {0} → utility {1}")
    @CsvSource({"1, 0.00", "2, 0.25", "3, 0.50", "4, 0.75", "5, 1.00"})
    void normalizesRatingsFromOneToFive(int rating, BigDecimal expectedUtility) {
        var criterion = UUID.randomUUID();
        var subject = UUID.randomUUID();
        var snapshot = snapshot(
                List.of(ratingOption(subject, criterion, rating), ratingOption(UUID.randomUUID(), criterion, 1)),
                List.of(new DecisionSnapshot.CriterionSnapshot(
                        criterion, "Fit", RATING_1_TO_5, NOT_APPLICABLE, BigDecimal.ONE, null, null, null)),
                List.of());

        var result = evaluator.evaluate(snapshot).options().getFirst();

        assertThat(result.contributions().getFirst().utility()).isEqualByComparingTo(expectedUtility);
        assertThat(result.score()).isEqualByComparingTo(expectedUtility.multiply(BigDecimal.valueOf(100)));
    }

    @Test
    void recommendsNothingWhenEveryOptionIsInfeasibleButStillScoresThem() {
        var criterion = UUID.randomUUID();
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        var snapshot = snapshot(
                List.of(ratingOption(a, criterion, 5), ratingOption(b, criterion, 3)),
                List.of(new DecisionSnapshot.CriterionSnapshot(
                        criterion, "Fit", RATING_1_TO_5, NOT_APPLICABLE, BigDecimal.ONE, null, null, null)),
                List.of(new DecisionSnapshot.ConstraintSnapshot(
                        UUID.randomUUID(), "Budget", MANUAL, Map.of(a, FAIL, b, FAIL))));

        var result = evaluator.evaluate(snapshot);

        assertThat(result.recommendedOptionId()).isNull();
        assertThat(result.options()).extracting(AlgorithmResult.OptionResult::feasible).containsExactly(false, false);
        assertThat(result.options()).extracting(AlgorithmResult.OptionResult::score)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("100.00"), new BigDecimal("50.00"));
    }

    @Test
    void recommendsTheHighestFeasibleOptionWhenTheTopScoreFailsAConstraint() {
        var criterion = UUID.randomUUID();
        var best = UUID.randomUUID();
        var second = UUID.randomUUID();
        var third = UUID.randomUUID();
        var snapshot = snapshot(
                List.of(ratingOption(third, criterion, 2), ratingOption(best, criterion, 5),
                        ratingOption(second, criterion, 4)),
                List.of(new DecisionSnapshot.CriterionSnapshot(
                        criterion, "Fit", RATING_1_TO_5, NOT_APPLICABLE, BigDecimal.ONE, null, null, null)),
                List.of(new DecisionSnapshot.ConstraintSnapshot(
                        UUID.randomUUID(), "Budget", MANUAL, Map.of(third, PASS, best, FAIL, second, PASS))));

        var result = evaluator.evaluate(snapshot);

        assertThat(result.recommendedOptionId()).isEqualTo(second);
    }

    @Test
    void listsEveryFailedConstraintInConstraintOrderAndIgnoresPassingOnes() {
        var criterion = UUID.randomUUID();
        var a = UUID.randomUUID();
        var b = UUID.randomUUID();
        var snapshot = snapshot(
                List.of(ratingOption(a, criterion, 3), ratingOption(b, criterion, 3)),
                List.of(new DecisionSnapshot.CriterionSnapshot(
                        criterion, "Fit", RATING_1_TO_5, NOT_APPLICABLE, BigDecimal.ONE, null, null, null)),
                List.of(
                        new DecisionSnapshot.ConstraintSnapshot(UUID.randomUUID(), "Budget", MANUAL, Map.of(a, FAIL, b, PASS)),
                        new DecisionSnapshot.ConstraintSnapshot(UUID.randomUUID(), "Port", MANUAL, Map.of(a, PASS, b, PASS)),
                        new DecisionSnapshot.ConstraintSnapshot(UUID.randomUUID(), "OS", MANUAL, Map.of(a, FAIL, b, PASS))));

        var result = evaluator.evaluate(snapshot);

        assertThat(result.options().getFirst().failedConstraints()).containsExactly("Budget", "OS");
        assertThat(result.options().getLast().failedConstraints()).isEmpty();
        assertThat(result.recommendedOptionId()).isEqualTo(b);
    }

    @ParameterizedTest(name = "weights {0}:{1}")
    @CsvSource({"2, 1", "20, 10", "0.2, 0.1"})
    void normalizesContributionsByTheWeightTotalRegardlessOfScale(BigDecimal priceWeight, BigDecimal fitWeight) {
        var price = UUID.randomUUID();
        var fit = UUID.randomUUID();
        var a = UUID.randomUUID();
        var snapshot = snapshot(
                List.of(new DecisionSnapshot.OptionSnapshot(a, "A", null, List.of(
                                new DecisionSnapshot.ValueSnapshot(price, BigDecimal.valueOf(1200), null, CONFIRMED, null, null),
                                new DecisionSnapshot.ValueSnapshot(fit, null, 4, CONFIRMED, null, null))),
                        new DecisionSnapshot.OptionSnapshot(UUID.randomUUID(), "B", null, List.of(
                                new DecisionSnapshot.ValueSnapshot(price, BigDecimal.valueOf(2000), null, CONFIRMED, null, null),
                                new DecisionSnapshot.ValueSnapshot(fit, null, 1, CONFIRMED, null, null)))),
                List.of(
                        new DecisionSnapshot.CriterionSnapshot(price, "Price", NUMERIC_UTILITY, LOWER_BETTER,
                                priceWeight, BigDecimal.valueOf(2000), BigDecimal.valueOf(1000), "USD"),
                        new DecisionSnapshot.CriterionSnapshot(fit, "Fit", RATING_1_TO_5, NOT_APPLICABLE,
                                fitWeight, null, null, null)),
                List.of());

        var result = evaluator.evaluate(snapshot).options().getFirst();

        assertThat(result.score()).isEqualByComparingTo("78.33");
        assertThat(result.contributions()).extracting(AlgorithmResult.Contribution::weightedPoints)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("53.33"), new BigDecimal("25.00"));
    }

    @Test
    void roundsScoresAndUtilitiesHalfUpToTwoDecimals() {
        var criterion = UUID.randomUUID();
        var a = UUID.randomUUID();
        var snapshot = snapshot(
                List.of(option(a, criterion, new BigDecimal("123.45")), option(UUID.randomUUID(), criterion, BigDecimal.ZERO)),
                List.of(new DecisionSnapshot.CriterionSnapshot(
                        criterion, "Battery", NUMERIC_UTILITY, DecisionTypes.PreferenceDirection.HIGHER_BETTER,
                        BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.valueOf(1000), "h")),
                List.of());

        var result = evaluator.evaluate(snapshot).options().getFirst();

        // utility 0.12345, 기여 12.345 → HALF_UP 12.35 (HALF_EVEN이면 12.34)
        assertThat(result.score()).isEqualTo(new BigDecimal("12.35"));
        assertThat(result.contributions().getFirst().weightedPoints()).isEqualTo(new BigDecimal("12.35"));
        assertThat(result.contributions().getFirst().utility()).isEqualTo(new BigDecimal("0.12"));
    }

    @Test
    void equalWeightsThatDoNotDivideEvenlyStillSumToAFullScore() {
        var first = UUID.randomUUID();
        var second = UUID.randomUUID();
        var third = UUID.randomUUID();
        var a = UUID.randomUUID();
        var criteria = List.of(first, second, third).stream().map(id -> new DecisionSnapshot.CriterionSnapshot(
                id, id.toString(), RATING_1_TO_5, NOT_APPLICABLE, BigDecimal.ONE, null, null, null)).toList();
        var snapshot = snapshot(
                List.of(new DecisionSnapshot.OptionSnapshot(a, "A", null, List.of(
                                rating(first, 5), rating(second, 5), rating(third, 5))),
                        new DecisionSnapshot.OptionSnapshot(UUID.randomUUID(), "B", null, List.of(
                                rating(first, 1), rating(second, 1), rating(third, 1)))),
                criteria, List.of());

        var result = evaluator.evaluate(snapshot);

        assertThat(result.options().getFirst().score()).isEqualTo(new BigDecimal("100.00"));
        assertThat(result.options().getFirst().contributions()).extracting(AlgorithmResult.Contribution::weightedPoints)
                .containsOnly(new BigDecimal("33.33"));
        assertThat(result.options().getLast().score()).isEqualTo(new BigDecimal("0.00"));
        assertThat(result.recommendedOptionId()).isEqualTo(a);
    }

    private DecisionSnapshot snapshot(List<DecisionSnapshot.OptionSnapshot> options,
                                      List<DecisionSnapshot.CriterionSnapshot> criteria,
                                      List<DecisionSnapshot.ConstraintSnapshot> constraints) {
        return new DecisionSnapshot(UUID.randomUUID(), 0, "Test", null, null, options, criteria, constraints);
    }

    private DecisionSnapshot.OptionSnapshot option(UUID id, UUID criterion, BigDecimal value) {
        return new DecisionSnapshot.OptionSnapshot(id, id.toString(), null, List.of(
                new DecisionSnapshot.ValueSnapshot(criterion, value, null, CONFIRMED, null, null)));
    }

    private DecisionSnapshot.OptionSnapshot ratingOption(UUID id, UUID criterion, int rating) {
        return new DecisionSnapshot.OptionSnapshot(id, id.toString(), null, List.of(rating(criterion, rating)));
    }

    private DecisionSnapshot.ValueSnapshot rating(UUID criterion, int rating) {
        return new DecisionSnapshot.ValueSnapshot(criterion, null, rating, CONFIRMED, null, null);
    }
}
