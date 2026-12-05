package com.decisionassistant.evaluation;

import com.decisionassistant.decision.Decision;
import com.decisionassistant.decision.DecisionTypes;
import com.decisionassistant.template.DecisionTemplateFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static com.decisionassistant.decision.DecisionTypes.CriterionKind.NUMERIC_UTILITY;
import static com.decisionassistant.decision.DecisionTypes.CriterionKind.RATING_1_TO_5;
import static com.decisionassistant.decision.DecisionTypes.PreferenceDirection.LOWER_BETTER;
import static com.decisionassistant.decision.DecisionTypes.PreferenceDirection.NOT_APPLICABLE;
import static com.decisionassistant.decision.DecisionTypes.ValueCertainty.CONFIRMED;
import static org.assertj.core.api.Assertions.assertThat;

class ReadinessAnalyzerTest {
    private final ReadinessAnalyzer analyzer = new ReadinessAnalyzer();

    @Test
    void reportsProvisionalRangesUntilEveryActiveCellIsKnown() {
        var decision = new Decision(UUID.randomUUID(), "휴대폰 비교", DecisionTypes.TemplateKey.PHONE,
                "phone-v1", Instant.EPOCH);
        new DecisionTemplateFactory().apply(decision);
        var first = decision.addOption(null, "A", null, null, null);
        decision.addOption(null, "B", null, null, null);
        var price = decision.criteria().stream().filter(item -> item.name().equals("가격")).findFirst().orElseThrow();
        decision.addValue(null, first.id(), price.id(), BigDecimal.valueOf(1_000_000), null,
                DecisionTypes.ValueCertainty.CONFIRMED, null, null);

        var result = analyzer.analyze(decision);

        assertThat(result.readiness()).isEqualTo("PROVISIONAL");
        // 활성 기준 6개 × 후보 2개 = 12칸 중 1칸만 알려졌다.
        assertThat(result.missingValues()).isEqualTo(11);
        assertThat(result.ranges()).hasSize(2);
        assertThat(result.ranges()).allSatisfy(range -> assertThat(range.upperScore())
                .isGreaterThanOrEqualTo(range.lowerScore()));
        // A: 가격 utility (1,000,000-3,000,000)/(300,000-3,000,000)=0.7407, share 16.67 → 12.35 ~ 12.35+5×16.67
        var a = result.ranges().stream().filter(range -> range.optionId().equals(first.id())).findFirst().orElseThrow();
        assertThat(a.lowerScore()).isEqualByComparingTo("12.35");
        assertThat(a.upperScore()).isEqualByComparingTo("95.68");
    }

    @Test
    void boundsEachMissingUtilityBetweenZeroAndOne() {
        var fixture = new Fixture();
        fixture.price(fixture.a, 1200);
        fixture.rating(fixture.b, 5);

        var result = analyzer.analyze(fixture.decision);

        // share: 가격 weight 2/3 → 66.67, 적합도 1/3 → 33.33
        // A: 가격 0.8×66.67=53.33, 적합도 미확인 → 53.33 ~ 86.67
        // B: 가격 미확인, 적합도 1×33.33 → 33.33 ~ 100.00
        assertThat(result.readiness()).isEqualTo("PROVISIONAL");
        assertThat(result.missingValues()).isEqualTo(2);
        assertThat(result.ranges()).extracting(ReadinessAnalyzer.OptionRange::optionName).containsExactly("B", "A");
        assertThat(result.ranges().getFirst().lowerScore()).isEqualByComparingTo("33.33");
        assertThat(result.ranges().getFirst().upperScore()).isEqualByComparingTo("100.00");
        assertThat(result.ranges().getLast().lowerScore()).isEqualByComparingTo("53.33");
        assertThat(result.ranges().getLast().upperScore()).isEqualByComparingTo("86.67");
        assertThat(result.summary())
                .isEqualTo("B의 가능한 점수 범위가 현재 가장 높습니다. 미확인 값 2개가 있어 결론은 잠정적입니다.");
    }

    @Test
    void completeInputIsReadyAndCollapsesRangesToTheAlgorithmScore() {
        var fixture = new Fixture();
        fixture.price(fixture.a, 1200);
        fixture.rating(fixture.a, 4);
        fixture.price(fixture.b, 1000);
        fixture.rating(fixture.b, 5);

        var result = analyzer.analyze(fixture.decision);
        var algorithm = new AlgorithmEvaluator().evaluate(new SnapshotFactory().create(fixture.decision));

        assertThat(result.readiness()).isEqualTo("VERIFIED_READY");
        assertThat(result.missingValues()).isZero();
        assertThat(result.summary()).isEqualTo("비교 입력이 준비됐습니다. 검증된 점수 평가를 실행할 수 있습니다.");
        assertThat(result.ranges()).extracting(ReadinessAnalyzer.OptionRange::optionName).containsExactly("B", "A");
        assertThat(result.ranges()).allSatisfy(range -> {
            var score = algorithm.options().stream().filter(option -> option.optionId().equals(range.optionId()))
                    .findFirst().orElseThrow().score();
            assertThat(range.lowerScore()).isEqualByComparingTo(score);
            assertThat(range.upperScore()).isEqualByComparingTo(score);
        });
        assertThat(result.ranges().getLast().lowerScore()).isEqualByComparingTo("78.33");
    }

    @Test
    void explainsWhatIsNeededWithoutOptions() {
        var fixture = new Fixture(0);

        var result = analyzer.analyze(fixture.decision);

        assertThat(result.readiness()).isEqualTo("PROVISIONAL");
        assertThat(result.ranges()).isEmpty();
        assertThat(result.summary()).isEqualTo("후보 링크를 추가하면 비교 초안을 만들 수 있습니다.");
    }

    @Test
    void singleCompleteOptionIsStillProvisional() {
        var fixture = new Fixture(1);
        fixture.price(fixture.a, 1200);
        fixture.rating(fixture.a, 4);

        var result = analyzer.analyze(fixture.decision);

        assertThat(result.readiness()).isEqualTo("PROVISIONAL");
        assertThat(result.missingValues()).isZero();
        assertThat(result.summary()).isEqualTo("첫 후보를 정리했습니다. 비교할 후보를 하나 더 추가하거나 대안 탐색을 사용하세요.");
    }

    @Test
    void criteriaWithoutAPositiveWeightOrInactiveDoNotCountAsActive() {
        var decision = new Decision(UUID.randomUUID(), "Test", DecisionTypes.TemplateKey.CUSTOM, "custom-v1", Instant.EPOCH);
        var a = decision.addOption(null, "A", null, null, null);
        var b = decision.addOption(null, "B", null, null, null);
        var zero = decision.addCriterion(null, "Zero", RATING_1_TO_5, NOT_APPLICABLE, BigDecimal.ZERO, null, null, null, true);
        decision.addCriterion(null, "Null", RATING_1_TO_5, NOT_APPLICABLE, null, null, null, null, true);
        decision.addCriterion(null, "Negative", RATING_1_TO_5, NOT_APPLICABLE, BigDecimal.valueOf(-1), null, null, null, true);
        decision.addCriterion(null, "Inactive", RATING_1_TO_5, NOT_APPLICABLE, BigDecimal.ONE, null, null, null, false);
        decision.addValue(null, a.id(), zero.id(), null, 5, CONFIRMED, null, null);
        decision.addValue(null, b.id(), zero.id(), null, 5, CONFIRMED, null, null);

        var result = analyzer.analyze(decision);

        assertThat(result.readiness()).isEqualTo("PROVISIONAL");
        assertThat(result.missingValues()).isZero();
        assertThat(result.ranges()).allSatisfy(range -> {
            assertThat(range.lowerScore()).isEqualByComparingTo("0");
            assertThat(range.upperScore()).isEqualByComparingTo("0");
        });
    }

    @Test
    void inactiveCriteriaDoNotCreateMissingValues() {
        var fixture = new Fixture();
        fixture.price(fixture.a, 1200);
        fixture.rating(fixture.a, 4);
        fixture.price(fixture.b, 1000);
        fixture.rating(fixture.b, 5);
        fixture.decision.addCriterion(null, "Inactive", RATING_1_TO_5, NOT_APPLICABLE, BigDecimal.ONE,
                null, null, null, false);

        var result = analyzer.analyze(fixture.decision);

        assertThat(result.readiness()).isEqualTo("VERIFIED_READY");
        assertThat(result.missingValues()).isZero();
    }

    @ParameterizedTest(name = "worst={0} best={1}")
    @CsvSource(value = {"null, 1000", "2000, null", "1000, 1000"}, nullValues = "null")
    void treatsUnusableNumericAnchorsAsMissing(BigDecimal worst, BigDecimal best) {
        var decision = new Decision(UUID.randomUUID(), "Test", DecisionTypes.TemplateKey.CUSTOM, "custom-v1", Instant.EPOCH);
        var a = decision.addOption(null, "A", null, null, null);
        var b = decision.addOption(null, "B", null, null, null);
        var price = decision.addCriterion(null, "Price", NUMERIC_UTILITY, LOWER_BETTER, BigDecimal.ONE,
                worst, best, "USD", true);
        decision.addValue(null, a.id(), price.id(), BigDecimal.valueOf(1200), null, CONFIRMED, null, null);
        decision.addValue(null, b.id(), price.id(), BigDecimal.valueOf(1500), null, CONFIRMED, null, null);

        var result = analyzer.analyze(decision);

        assertThat(result.readiness()).isEqualTo("PROVISIONAL");
        assertThat(result.missingValues()).isEqualTo(2);
        assertThat(result.ranges()).allSatisfy(range -> {
            assertThat(range.lowerScore()).isEqualByComparingTo("0.00");
            assertThat(range.upperScore()).isEqualByComparingTo("100.00");
        });
    }

    @Test
    void treatsAValueWithoutTheMatchingFieldAsMissing() {
        var fixture = new Fixture();
        fixture.price(fixture.a, 1200);
        fixture.price(fixture.b, 1000);
        fixture.rating(fixture.b, 5);
        // 적합도 칸에 rating 없이 numericValue만 있다.
        fixture.decision.addValue(null, fixture.a.id(), fixture.fit.id(), BigDecimal.valueOf(4), null, CONFIRMED, null, null);

        var result = analyzer.analyze(fixture.decision);

        assertThat(result.missingValues()).isEqualTo(1);
        assertThat(result.readiness()).isEqualTo("PROVISIONAL");
    }

    @ParameterizedTest(name = "price={0} rating={1} → {2}")
    @CsvSource({
            "500, 5, 100.00",
            "2500, 1, 0.00",
            "1000, 1, 66.67",
            "2000, 5, 33.33"
    })
    void clampsNumericValuesAndNormalizesBoundaryRatings(int price, int rating, BigDecimal expected) {
        var fixture = new Fixture();
        fixture.price(fixture.a, price);
        fixture.rating(fixture.a, rating);
        fixture.price(fixture.b, 1500);
        fixture.rating(fixture.b, 3);

        var range = analyzer.analyze(fixture.decision).ranges().stream()
                .filter(item -> item.optionId().equals(fixture.a.id())).findFirst().orElseThrow();

        assertThat(range.lowerScore()).isEqualByComparingTo(expected);
        assertThat(range.upperScore()).isEqualByComparingTo(expected);
    }

    @Test
    void sortsRangesByUpperScoreDescending() {
        var fixture = new Fixture(3);
        fixture.price(fixture.a, 2000);
        fixture.rating(fixture.a, 1);
        fixture.price(fixture.b, 1500);
        fixture.price(fixture.c, 1000);
        fixture.rating(fixture.c, 3);

        var result = analyzer.analyze(fixture.decision);

        // A 0~0, B 33.33~66.67(가격 0.5×66.67, 적합도 미확인), C 66.67+16.67=83.33
        assertThat(result.ranges()).extracting(ReadinessAnalyzer.OptionRange::optionName).containsExactly("C", "B", "A");
        assertThat(result.ranges()).extracting(ReadinessAnalyzer.OptionRange::upperScore)
                .usingElementComparator(BigDecimal::compareTo)
                .containsExactly(new BigDecimal("83.33"), new BigDecimal("66.67"), new BigDecimal("0.00"));
    }

    /** 가격(LOWER_BETTER 2000→1000, weight 2)과 적합도(rating, weight 1)를 가진 CUSTOM Decision. */
    private static final class Fixture {
        final Decision decision = new Decision(UUID.randomUUID(), "Test", DecisionTypes.TemplateKey.CUSTOM,
                "custom-v1", Instant.EPOCH);
        final com.decisionassistant.decision.Criterion price = decision.addCriterion(null, "Price", NUMERIC_UTILITY,
                LOWER_BETTER, BigDecimal.valueOf(2), BigDecimal.valueOf(2000), BigDecimal.valueOf(1000), "USD", true);
        final com.decisionassistant.decision.Criterion fit = decision.addCriterion(null, "Fit", RATING_1_TO_5,
                NOT_APPLICABLE, BigDecimal.ONE, null, null, null, true);
        final com.decisionassistant.decision.DecisionOption a;
        final com.decisionassistant.decision.DecisionOption b;
        final com.decisionassistant.decision.DecisionOption c;

        Fixture() {
            this(2);
        }

        Fixture(int options) {
            a = options > 0 ? decision.addOption(null, "A", null, null, null) : null;
            b = options > 1 ? decision.addOption(null, "B", null, null, null) : null;
            c = options > 2 ? decision.addOption(null, "C", null, null, null) : null;
        }

        void price(com.decisionassistant.decision.DecisionOption option, int value) {
            decision.addValue(null, option.id(), price.id(), BigDecimal.valueOf(value), null, CONFIRMED, null, null);
        }

        void rating(com.decisionassistant.decision.DecisionOption option, int value) {
            decision.addValue(null, option.id(), fit.id(), null, value, CONFIRMED, null, null);
        }
    }
}
