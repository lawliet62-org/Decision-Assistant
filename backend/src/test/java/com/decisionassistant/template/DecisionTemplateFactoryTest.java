package com.decisionassistant.template;

import com.decisionassistant.decision.Criterion;
import com.decisionassistant.decision.Decision;
import com.decisionassistant.decision.DecisionConstraint;
import com.decisionassistant.decision.DecisionTypes;
import com.decisionassistant.evaluation.AlgorithmEvaluator;
import com.decisionassistant.evaluation.SnapshotFactory;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import static com.decisionassistant.decision.DecisionTypes.ConstraintKind.MANUAL;
import static com.decisionassistant.decision.DecisionTypes.ConstraintKind.NUMERIC_MAX;
import static com.decisionassistant.decision.DecisionTypes.ConstraintKind.NUMERIC_MIN;
import static com.decisionassistant.decision.DecisionTypes.CriterionKind.NUMERIC_UTILITY;
import static com.decisionassistant.decision.DecisionTypes.CriterionKind.RATING_1_TO_5;
import static com.decisionassistant.decision.DecisionTypes.PreferenceDirection.HIGHER_BETTER;
import static com.decisionassistant.decision.DecisionTypes.PreferenceDirection.LOWER_BETTER;
import static com.decisionassistant.decision.DecisionTypes.PreferenceDirection.NOT_APPLICABLE;
import static org.assertj.core.api.Assertions.*;

class DecisionTemplateFactoryTest {

    private final DecisionTemplateFactory factory = new DecisionTemplateFactory();

    @Test void earbudsSeedUsesApprovedDefaultsWithoutChangingEvaluator() {
        var decision = applied(DecisionTypes.TemplateKey.EARBUDS);
        assertThat(decision.templateVersion()).isEqualTo("earbuds-v1");
        assertThat(decision.criteria()).extracting(item -> item.name())
                .containsExactly("가격", "음질", "착용감", "노이즈 캔슬링", "배터리 적합도");
        assertThat(decision.criteria()).allSatisfy(item -> {
            assertThat(item.weight()).isEqualByComparingTo(BigDecimal.ONE);
            assertThat(item.active()).isTrue();
        });
        // BR-TPL-01: 가격 최선 50,000원·최악 500,000원
        var price = decision.criteria().getFirst();
        assertThat(price.kind()).isEqualTo(NUMERIC_UTILITY);
        assertThat(price.direction()).isEqualTo(LOWER_BETTER);
        assertThat(price.bestAnchor()).isEqualByComparingTo("50000");
        assertThat(price.worstAnchor()).isEqualByComparingTo("500000");
        assertThat(price.unit()).isEqualTo("KRW");
        assertThat(decision.criteria().subList(1, 5)).allSatisfy(item -> {
            assertThat(item.kind()).isEqualTo(DecisionTypes.CriterionKind.RATING_1_TO_5);
            assertThat(item.direction()).isEqualTo(NOT_APPLICABLE);
            assertThat(item.worstAnchor()).isNull();
            assertThat(item.bestAnchor()).isNull();
        });
        assertThat(decision.constraints()).hasSize(2).allSatisfy(item -> assertThat(item.active()).isFalse());
        var budget = decision.constraints().getFirst();
        assertThat(budget.name()).isEqualTo("최대 예산");
        assertThat(budget.kind()).isEqualTo(NUMERIC_MAX);
        assertThat(budget.criterionId()).isEqualTo(price.id());
        assertThat(budget.threshold()).isNull();
        assertThat(budget.unit()).isEqualTo("KRW");
        assertThat(decision.constraints().getLast().name()).isEqualTo("필수 호환성");
        assertThat(decision.constraints().getLast().kind()).isEqualTo(MANUAL);
        assertThat(decision.constraints().getLast().criterionId()).isNull();
    }

    @ParameterizedTest(name = "{0} → {1}")
    @CsvSource({
            "LAPTOP, laptop-v2", "PHONE, phone-v1", "TABLET, tablet-v1",
            "MONITOR, monitor-v1", "EARBUDS, earbuds-v1", "CUSTOM, custom-v1"
    })
    void versionsEachTemplateAndApplyKeepsTheDecisionTemplateVersion(DecisionTypes.TemplateKey key, String version) {
        assertThat(factory.version(key)).isEqualTo(version);

        var decision = applied(key);

        assertThat(decision.templateKey()).isEqualTo(key);
        assertThat(decision.templateVersion()).isEqualTo(version);
    }

    @Test void laptopSeedsNumericSpecsRatingsAndInactiveConstraints() {
        var decision = applied(DecisionTypes.TemplateKey.LAPTOP);

        assertThat(decision.criteria()).extracting(Criterion::name)
                .containsExactly("가격", "무게", "배터리", "메모리", "스토리지", "성능 적합도", "디스플레이 적합도");
        assertNumeric(criterion(decision, "가격"), LOWER_BETTER, "4000000", "700000", "KRW");
        assertNumeric(criterion(decision, "무게"), LOWER_BETTER, "3", "0.8", "kg");
        assertNumeric(criterion(decision, "배터리"), HIGHER_BETTER, "4", "20", "hours");
        assertNumeric(criterion(decision, "메모리"), HIGHER_BETTER, "8", "64", "GB");
        assertNumeric(criterion(decision, "스토리지"), HIGHER_BETTER, "256", "2048", "GB");
        assertThat(decision.criteria().subList(5, 7)).allSatisfy(item -> assertThat(item.kind()).isEqualTo(RATING_1_TO_5));
        assertThat(decision.criteria()).allSatisfy(item -> {
            assertThat(item.weight()).isEqualByComparingTo(BigDecimal.ONE);
            assertThat(item.active()).isTrue();
        });

        assertThat(decision.constraints()).extracting(DecisionConstraint::name)
                .containsExactly("최대 예산", "최소 메모리", "최소 스토리지", "최대 무게", "필수 OS·포트·호환성");
        assertThat(decision.constraints()).allSatisfy(item -> {
            assertThat(item.active()).isFalse();
            assertThat(item.threshold()).isNull();
        });
        assertLinked(decision, "최대 예산", NUMERIC_MAX, "가격");
        assertLinked(decision, "최소 메모리", NUMERIC_MIN, "메모리");
        assertLinked(decision, "최소 스토리지", NUMERIC_MIN, "스토리지");
        assertLinked(decision, "최대 무게", NUMERIC_MAX, "무게");
        assertThat(constraint(decision, "필수 OS·포트·호환성").kind()).isEqualTo(MANUAL);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = DecisionTypes.TemplateKey.class, names = {"PHONE", "TABLET", "MONITOR"})
    void personalDevicesSharePriceRatingsAndInactiveBudgetAndCompatibility(DecisionTypes.TemplateKey key) {
        var decision = applied(key);

        assertThat(decision.criteria()).extracting(Criterion::name)
                .containsExactly("가격", "성능 적합도", "휴대성", "배터리 적합도", "디스플레이 적합도", "생태계·호환성");
        assertNumeric(criterion(decision, "가격"), LOWER_BETTER, "3000000", "300000", "KRW");
        assertThat(decision.criteria().subList(1, 6)).allSatisfy(item -> {
            assertThat(item.kind()).isEqualTo(RATING_1_TO_5);
            assertThat(item.direction()).isEqualTo(NOT_APPLICABLE);
        });
        assertThat(decision.criteria()).allSatisfy(item -> assertThat(item.weight()).isEqualByComparingTo(BigDecimal.ONE));
        assertThat(decision.constraints()).extracting(DecisionConstraint::name).containsExactly("최대 예산", "필수 호환성");
        assertThat(decision.constraints()).allSatisfy(item -> assertThat(item.active()).isFalse());
        assertLinked(decision, "최대 예산", NUMERIC_MAX, "가격");
        assertThat(constraint(decision, "필수 호환성").kind()).isEqualTo(MANUAL);
    }

    @Test void customAddsNoCriteriaOrConstraints() {
        var decision = applied(DecisionTypes.TemplateKey.CUSTOM);

        assertThat(decision.criteria()).isEmpty();
        assertThat(decision.constraints()).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(value = DecisionTypes.TemplateKey.class, names = "CUSTOM", mode = EnumSource.Mode.EXCLUDE)
    void seededAnchorsSatisfyEvaluationRulesOnceValuesAreFilled(DecisionTypes.TemplateKey key) {
        var decision = applied(key);
        var best = decision.addOption(null, "Best", null, null, null);
        var worst = decision.addOption(null, "Worst", null, null, null);
        for (var criterion : decision.criteria()) {
            if (criterion.kind() == NUMERIC_UTILITY) {
                decision.addValue(null, best.id(), criterion.id(), criterion.bestAnchor(), null,
                        DecisionTypes.ValueCertainty.CONFIRMED, null, null);
                decision.addValue(null, worst.id(), criterion.id(), criterion.worstAnchor(), null,
                        DecisionTypes.ValueCertainty.CONFIRMED, null, null);
            } else {
                decision.addValue(null, best.id(), criterion.id(), null, 5, DecisionTypes.ValueCertainty.CONFIRMED, null, null);
                decision.addValue(null, worst.id(), criterion.id(), null, 1, DecisionTypes.ValueCertainty.CONFIRMED, null, null);
            }
        }

        var result = new AlgorithmEvaluator().evaluate(new SnapshotFactory().create(decision));

        assertThat(result.recommendedOptionId()).isEqualTo(best.id());
        assertThat(result.options().getFirst().score()).isEqualByComparingTo("100.00");
        assertThat(result.options().getLast().score()).isEqualByComparingTo("0.00");
    }

    private Decision applied(DecisionTypes.TemplateKey key) {
        var decision = new Decision(UUID.randomUUID(), "Test", key, factory.version(key), Instant.EPOCH);
        factory.apply(decision);
        return decision;
    }

    private Criterion criterion(Decision decision, String name) {
        return decision.criteria().stream().filter(item -> item.name().equals(name)).findFirst().orElseThrow();
    }

    private DecisionConstraint constraint(Decision decision, String name) {
        return decision.constraints().stream().filter(item -> item.name().equals(name)).findFirst().orElseThrow();
    }

    private void assertNumeric(Criterion criterion, DecisionTypes.PreferenceDirection direction,
                               String worst, String best, String unit) {
        assertThat(criterion.kind()).isEqualTo(NUMERIC_UTILITY);
        assertThat(criterion.direction()).isEqualTo(direction);
        assertThat(criterion.worstAnchor()).isEqualByComparingTo(worst);
        assertThat(criterion.bestAnchor()).isEqualByComparingTo(best);
        assertThat(criterion.unit()).isEqualTo(unit);
    }

    private void assertLinked(Decision decision, String constraintName, DecisionTypes.ConstraintKind kind,
                              String criterionName) {
        var constraint = constraint(decision, constraintName);
        assertThat(constraint.kind()).isEqualTo(kind);
        assertThat(constraint.criterionId()).isEqualTo(criterion(decision, criterionName).id());
    }
}
