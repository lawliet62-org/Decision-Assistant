package com.decisionassistant.decision;

import com.decisionassistant.common.InvalidDecisionException;
import com.decisionassistant.guidance.DiscoveryContracts.*;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

/** BR-CMP-01·BR-CMP-02, docs/api-contract.md의 `PUT /decisions/{id}/comparison` 조건. */
class ComparisonTest {
    private static ValidatorFactory factory;
    private static Validator validator;
    private final Instant now = Instant.parse("2026-11-05T00:00:00Z");
    private final UUID option = UUID.randomUUID();

    @BeforeAll
    static void setUpValidator() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void closeValidator() {
        factory.close();
    }

    private Comparison.State state(List<Comparison.Confirmation> confirmations) {
        return new Comparison.State(new Comparison.Settings(new BigDecimal("100000"), true, "iOS", "가격", List.of()), confirmations);
    }
    private Comparison.State budgetOnly(String budget) {
        return new Comparison.State(new Comparison.Settings(new BigDecimal(budget), false, null, "가격", List.of()), List.of());
    }
    private OfficialOffer offer(String price, String currency, Instant fetchedAt) {
        return new OfficialOffer("https://example.com/product", "시험 판매처", price == null ? null : new BigDecimal(price),
                currency, null, fetchedAt, "OBSERVED_KRW_PRICE", "catalog-v1");
    }
    private DecisionDtos.ProductFactsData product(UUID optionId, List<ProductFact> facts, OfficialOffer offer) {
        return new DecisionDtos.ProductFactsData(optionId, facts, now, null, List.of(), offer, null, null);
    }
    private DecisionDtos.ProductFactsData product(List<ProductFact> facts, Instant priceTime) {
        return product(option, facts, offer("90000", "KRW", priceTime));
    }
    private ProductFact fact(String name, String value, String quote, String verification) {
        return new ProductFact(name, value, "https://example.com/manual", quote, now, verification);
    }
    private Comparison.OptionComparison only(Comparison.State state, DecisionDtos.ProductFactsData product) {
        return Comparison.calculate(state, List.of(product), now).options().getFirst();
    }

    @Test
    void missingConflictingAndAppOnlyFactsRemainUnknown() {
        var facts = List.of(fact("ANC 지원", "지원", "ANC 지원", "UNREVIEWED"),
                fact("ANC 지원", "미지원", "ANC 미지원", "UNREVIEWED"),
                fact("호환성", "iOS", "iOS 앱 지원", "UNREVIEWED"));
        var result = Comparison.calculate(state(List.of()), List.of(product(facts, now.minusSeconds(72 * 3600))), now).options().getFirst();
        assertThat(result.price()).isNull();
        assertThat(result.priceOrigin()).isNull();
        assertThat(result.checks()).hasSize(3).allMatch(check -> check.status() == RequirementStatus.UNKNOWN);
        assertThat(result.checks().getFirst().unknownReason()).isEqualTo(UnknownReason.CONFLICT);
        // 상충은 CONFLICT, 앱 지원만 있는 호환성은 AMBIGUOUS, 유효 가격이 없는 예산은 MISSING으로 남는다.
        assertThat(result.checks()).extracting(RequirementCheck::id, RequirementCheck::status, RequirementCheck::unknownReason)
                .containsExactly(tuple("anc", RequirementStatus.UNKNOWN, UnknownReason.CONFLICT),
                        tuple("compatibility", RequirementStatus.UNKNOWN, UnknownReason.AMBIGUOUS),
                        tuple("budget", RequirementStatus.UNKNOWN, UnknownReason.MISSING));
    }

    @Test
    void directConfirmationOverridesOnlyItsFeatureAndPriceUsesConfirmedInput() {
        var facts = List.of(fact("ANC 지원", "미지원", "ANC 미지원", "UNREVIEWED"),
                fact("가격", "120000 KRW", "사용자 확인 가격", "CONFIRMED"));
        var state = state(List.of(new Comparison.Confirmation(option, "anc", true, "설명서", null, now),
                new Comparison.Confirmation(option, "Android", true, "직접 연결", null, now)));
        var result = Comparison.calculate(state, List.of(product(facts, now)), now).options().getFirst();
        assertThat(result.price()).isEqualByComparingTo("120000");
        assertThat(result.priceOrigin()).isEqualTo("사용자 확인");
        assertThat(result.checks()).extracting(RequirementCheck::status)
                .containsExactly(RequirementStatus.MEETS, RequirementStatus.UNKNOWN, RequirementStatus.BELOW);
        assertThat(result.checks().getFirst().facts().getFirst().quote()).startsWith("사용자 직접 확인:");
        // 판정 근거는 사용자 확인 1건으로 대체되고, 수집 근거는 확인을 빼면 그대로 다시 쓰인다(BR-CMP-01).
        assertThat(result.checks().getFirst().facts()).singleElement().satisfies(confirmed -> {
            assertThat(confirmed.name()).isEqualTo("ANC 지원");
            assertThat(confirmed.value()).isEqualTo("지원");
            assertThat(confirmed.verificationStatus()).isEqualTo("CONFIRMED");
        });
        var collected = Comparison.calculate(state(List.of()), List.of(product(facts, now)), now).options().getFirst();
        assertThat(collected.checks().getFirst().status()).isEqualTo(RequirementStatus.BELOW);
        assertThat(collected.checks().getFirst().facts()).containsExactly(facts.getFirst());
        var refreshed = Comparison.calculate(state, List.of(product(List.of(), now)), now);
        assertThat(refreshed.options().getFirst().checks().getFirst().status()).isEqualTo(RequirementStatus.MEETS);
    }

    @Test
    void conditionChangeRecalculatesFromSameEvidenceWithoutFillingUnknowns() {
        var product = product(List.of(fact("ANC 지원", "미지원", "ANC 미지원", "UNREVIEWED")), now);
        var original = Comparison.calculate(state(List.of()), List.of(product), now);
        var relaxed = new Comparison.State(new Comparison.Settings(null, false, null, "배터리", List.of(option)), List.of());
        var relaxedResult = Comparison.calculate(relaxed, List.of(product), now).options();
        assertThat(relaxedResult.getFirst().checks()).isEmpty();
        // 비교 표시에서 보류한 후보도 계산 결과에서 빠지지 않고 같은 가격 근거를 쓴다(BR-CMP-01).
        assertThat(relaxedResult).singleElement().satisfies(item -> {
            assertThat(item.optionId()).isEqualTo(option);
            assertThat(item.price()).isEqualByComparingTo("90000");
            assertThat(item.priceOrigin()).isEqualTo("수집 가격");
        });
        assertThat(original.options().getFirst().checks().getFirst().status()).isEqualTo(RequirementStatus.BELOW);
        assertThat(original.options().getFirst().checks()).extracting(RequirementCheck::id, RequirementCheck::status, RequirementCheck::unknownReason)
                .containsExactly(tuple("anc", RequirementStatus.BELOW, null),
                        tuple("compatibility", RequirementStatus.UNKNOWN, UnknownReason.MISSING),
                        tuple("budget", RequirementStatus.MEETS, null));
        var android = new Comparison.State(new Comparison.Settings(new BigDecimal("100000"), true, "Android", "가격", List.of()), List.of());
        assertThat(only(android, product).checks().get(1))
                .extracting(RequirementCheck::requiredValue, RequirementCheck::status, RequirementCheck::unknownReason)
                .containsExactly("Android", RequirementStatus.UNKNOWN, UnknownReason.MISSING);
        assertThat(Comparison.calculate(state(List.of()), List.of(product), now)).isEqualTo(original);
    }

    @Test
    void disputedOrUnreadableConfirmedPriceDoesNotFallBackToCollectedPrice() {
        for (var fact : List.of(fact("가격", "90000 KRW", "가격 이견", "DISPUTED"),
                fact("가격", null, "수치 없음", "CONFIRMED"),
                fact("가격", "약 12만원", "대략", "CONFIRMED"))) {
            var result = Comparison.calculate(state(List.of()), List.of(product(List.of(fact), now)), now).options().getFirst();
            assertThat(result.price()).isNull();
            assertThat(result.priceOrigin()).isNull();
            assertThat(result.checks().getLast().status()).isEqualTo(RequirementStatus.UNKNOWN);
            assertThat(result.checks().getLast().unknownReason()).isEqualTo(UnknownReason.MISSING);
        }
    }

    @Test
    void freshCollectedKrwPriceIsUsedWithSynthesizedEvidence() {
        var result = only(budgetOnly("100000"), product(List.of(), now));

        assertThat(result.price()).isEqualByComparingTo("90000");
        assertThat(result.priceOrigin()).isEqualTo("수집 가격");
        assertThat(result.checks()).singleElement().satisfies(check -> {
            assertThat(check.id()).isEqualTo("budget");
            assertThat(check.label()).isEqualTo("최대 예산");
            assertThat(check.requiredValue()).isEqualTo("100000원");
            assertThat(check.status()).isEqualTo(RequirementStatus.MEETS);
            assertThat(check.unknownReason()).isNull();
            assertThat(check.facts()).singleElement().satisfies(evidence -> {
                assertThat(evidence.name()).isEqualTo("가격");
                assertThat(evidence.value()).isEqualTo("90000 KRW");
                assertThat(evidence.sourceUrl()).isEqualTo("https://example.com/product");
                assertThat(evidence.quote()).isEqualTo("수집 가격");
                assertThat(evidence.fetchedAt()).isEqualTo(now);
                assertThat(evidence.verificationStatus()).isEqualTo("UNREVIEWED");
            });
        });
    }

    @ParameterizedTest
    @CsvSource({"90001, MEETS", "90000, MEETS", "89999, BELOW"})
    void budgetIncludesAPriceEqualToTheMaximum(String budget, RequirementStatus expected) {
        assertThat(only(budgetOnly(budget), product(List.of(), now)).checks().getFirst().status()).isEqualTo(expected);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {"120000 KRW|120000", "1,200,000원|1200000", "120 000 KRW|120000", "120000|120000"})
    void confirmedPriceNotationIsReadAndPreferredOverCollectedPrice(String value, String expected) {
        var confirmed = fact("가격", value, "영수증", "CONFIRMED");

        var result = only(budgetOnly("100000"), product(List.of(confirmed), now));

        assertThat(result.price()).isEqualByComparingTo(expected);
        assertThat(result.priceOrigin()).isEqualTo("사용자 확인");
        assertThat(result.checks().getFirst().status()).isEqualTo(RequirementStatus.BELOW);
        assertThat(result.checks().getFirst().facts()).containsExactly(confirmed);
    }

    @Test
    void unreviewedPriceFactIsNotTreatedAsConfirmed() {
        var result = only(budgetOnly("100000"), product(List.of(fact("가격", "120000 KRW", "수집", "UNREVIEWED")), now));

        assertThat(result.price()).isEqualByComparingTo("90000");
        assertThat(result.priceOrigin()).isEqualTo("수집 가격");
    }

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {"90000, USD", "0, KRW", "-1, KRW", "null, KRW"})
    void invalidCollectedOfferLeavesPriceUnknown(String price, String currency) {
        var result = only(budgetOnly("100000"), product(option, List.of(), offer(price, currency, now)));

        assertThat(result.price()).isNull();
        assertThat(result.priceOrigin()).isNull();
        assertThat(result.checks()).singleElement().satisfies(check -> {
            assertThat(check.status()).isEqualTo(RequirementStatus.UNKNOWN);
            assertThat(check.unknownReason()).isEqualTo(UnknownReason.MISSING);
            assertThat(check.facts()).isEmpty();
        });
    }

    @Test
    void missingOfferLeavesPriceUnknownWithoutFailing() {
        var result = only(budgetOnly("100000"), product(option, List.of(), null));

        assertThat(result.price()).isNull();
        assertThat(result.checks().getFirst().status()).isEqualTo(RequirementStatus.UNKNOWN);
    }

    @Test
    void nonPositiveConfirmedPriceIsNotUsed() {
        var zero = fact("가격", "0 KRW", "영수증", "CONFIRMED");

        var result = only(budgetOnly("100000"), product(List.of(zero), now));

        assertThat(result.price()).isNull();
        assertThat(result.priceOrigin()).isNull();
        assertThat(result.checks().getFirst().status()).isEqualTo(RequirementStatus.UNKNOWN);
        assertThat(result.checks().getFirst().facts()).containsExactly(zero);
    }

    /** 수집 가격은 조회 시각부터 72시간 미만이고 미래 시각이 아닐 때만 유효하다(CatalogDiscovery.fresh). */
    @ParameterizedTest
    @CsvSource({"0, true", "259199, true", "259200, false", "-1, false"})
    void collectedPriceExpiresAfterSeventyTwoHours(long ageSeconds, boolean used) {
        var result = only(budgetOnly("100000"), product(List.of(), now.minusSeconds(ageSeconds)));

        if (used) {
            assertThat(result.price()).isEqualByComparingTo("90000");
            assertThat(result.checks().getFirst().status()).isEqualTo(RequirementStatus.MEETS);
        } else {
            assertThat(result.price()).isNull();
            assertThat(result.checks().getFirst().status()).isEqualTo(RequirementStatus.UNKNOWN);
        }
    }

    @Test
    void noConditionsMeansNoChecksButPriceIsStillShown() {
        var none = new Comparison.State(new Comparison.Settings(null, false, null, "가격", List.of()), List.of());

        var result = only(none, product(List.of(), now));

        assertThat(result.checks()).isEmpty();
        assertThat(result.price()).isEqualByComparingTo("90000");
        assertThat(result.priceOrigin()).isEqualTo("수집 가격");
    }

    @Test
    void checksFollowAncCompatibilityBudgetOrder() {
        assertThat(only(state(List.of()), product(List.of(), now)).checks()).extracting(RequirementCheck::id)
                .containsExactly("anc", "compatibility", "budget");
        var compatibilityOnly = new Comparison.State(new Comparison.Settings(null, false, "멀티포인트", "가격", List.of()), List.of());
        assertThat(only(compatibilityOnly, product(List.of(), now)).checks()).extracting(RequirementCheck::id)
                .containsExactly("compatibility");
    }

    @Test
    void unsupportedConfirmationOverridesCollectedSupport() {
        var collected = fact("ANC 지원", "지원", "ANC 지원", "UNREVIEWED");
        assertThat(only(state(List.of()), product(List.of(collected), now)).checks().getFirst().status())
                .isEqualTo(RequirementStatus.MEETS);
        var confirmed = state(List.of(new Comparison.Confirmation(option, "anc", false, "매장 확인",
                "https://example.com/store", now.minusSeconds(60))));

        var check = only(confirmed, product(List.of(collected), now)).checks().getFirst();

        assertThat(check.status()).isEqualTo(RequirementStatus.BELOW);
        assertThat(check.unknownReason()).isNull();
        assertThat(check.facts()).singleElement().satisfies(fact -> {
            assertThat(fact.value()).isEqualTo("미지원");
            assertThat(fact.sourceUrl()).isEqualTo("https://example.com/store");
            assertThat(fact.fetchedAt()).isEqualTo(now.minusSeconds(60));
            assertThat(fact.quote()).isEqualTo("사용자 직접 확인: anc · 매장 확인");
        });
    }

    @Test
    void confirmationAppliesOnlyToItsOwnOption() {
        var other = UUID.randomUUID();
        var collected = fact("ANC 지원", "미지원", "ANC 미지원", "UNREVIEWED");
        var confirmed = state(List.of(new Comparison.Confirmation(other, "anc", true, null, null, now),
                new Comparison.Confirmation(other, "iOS", true, null, null, now)));

        var results = Comparison.calculate(confirmed, List.of(product(List.of(collected), now),
                product(other, List.of(collected), offer("90000", "KRW", now))), now).options();

        assertThat(results.get(0).checks()).extracting(RequirementCheck::status)
                .containsExactly(RequirementStatus.BELOW, RequirementStatus.UNKNOWN, RequirementStatus.MEETS);
        assertThat(results.get(1).checks()).extracting(RequirementCheck::status)
                .containsExactly(RequirementStatus.MEETS, RequirementStatus.MEETS, RequirementStatus.MEETS);
    }

    @Test
    void confirmationWithoutNoteDoesNotPrintNull() {
        var confirmed = state(List.of(new Comparison.Confirmation(option, "iOS", true, null, null, now)));

        var check = only(confirmed, product(List.of(), now)).checks().get(1);

        assertThat(check.status()).isEqualTo(RequirementStatus.MEETS);
        assertThat(check.facts()).singleElement().satisfies(fact -> {
            assertThat(fact.name()).isEqualTo("호환성");
            assertThat(fact.quote()).isEqualTo("사용자 직접 확인: iOS · ").doesNotContain("null");
        });
    }

    // validate

    private Decision earbuds(int options) {
        var decision = new Decision(UUID.randomUUID(), "이어폰", DecisionTypes.TemplateKey.EARBUDS, "earbuds-v1", now);
        for (int i = 0; i < options; i++) decision.addOption(null, "후보 " + i, null, null, null);
        return decision;
    }
    private Comparison.Settings settings(String compatibility, String focus, List<UUID> deferred) {
        return new Comparison.Settings(null, false, compatibility, focus, deferred);
    }
    private void assertRejected(Decision decision, Comparison.Settings settings, String message) {
        assertThatThrownBy(() -> Comparison.validate(decision, settings))
                .isInstanceOf(InvalidDecisionException.class)
                .satisfies(error -> assertThat(((InvalidDecisionException) error).violations()).containsExactly(message));
    }

    @ParameterizedTest
    @EnumSource(value = DecisionTypes.TemplateKey.class, names = "EARBUDS", mode = EnumSource.Mode.EXCLUDE)
    void comparisonConditionsAreOnlyForEarbuds(DecisionTypes.TemplateKey template) {
        var decision = new Decision(UUID.randomUUID(), "다른 제품", template, "v1", now);

        assertRejected(decision, settings(null, "가격", List.of()), "조건 비교는 현재 무선 이어폰에서 제공합니다.");
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"Android", "iOS", "멀티포인트"})
    void documentedCompatibilityValuesAreAccepted(String compatibility) {
        assertThatCode(() -> Comparison.validate(earbuds(1), settings(compatibility, "가격", List.of()))).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"Windows", "android", "", "IOS"})
    void otherCompatibilityValuesAreRejected(String compatibility) {
        assertRejected(earbuds(1), settings(compatibility, "가격", List.of()), "지원하지 않는 비교 조건입니다.");
    }

    @ParameterizedTest
    @ValueSource(strings = {"가격", "ANC 지원", "호환성", "배터리", "무게"})
    void documentedFocusValuesAreAccepted(String focus) {
        assertThatCode(() -> Comparison.validate(earbuds(1), settings("iOS", focus, List.of()))).doesNotThrowAnyException();
    }

    @ParameterizedTest
    @ValueSource(strings = {"디자인", "price", " 가격"})
    void otherFocusValuesAreRejected(String focus) {
        assertRejected(earbuds(1), settings(null, focus, List.of()), "지원하지 않는 비교 조건입니다.");
    }

    @Test
    void deferredOptionsMustBeDistinctCurrentOptions() {
        var decision = earbuds(2);
        var first = decision.options().get(0).id();
        var second = decision.options().get(1).id();

        assertThatCode(() -> Comparison.validate(decision, settings(null, "가격", List.of(first, second)))).doesNotThrowAnyException();
        assertRejected(decision, settings(null, "가격", List.of(UUID.randomUUID())), "보류할 후보는 현재 비교의 후보여야 합니다.");
        assertRejected(decision, settings(null, "가격", List.of(first, first)), "보류할 후보는 현재 비교의 후보여야 합니다.");
        assertRejected(earbuds(2), settings(null, "가격", List.of(first)), "보류할 후보는 현재 비교의 후보여야 합니다.");
    }

    // initial

    @Test
    void initialStateWithoutDiscoveryUsesContextBudgetAndNeutralConditions() {
        var decision = earbuds(1);
        decision.updateDraft("이어폰", new DecisionContext(null, new BigDecimal("150000"), "KRW", null), now);

        var state = Comparison.initial(decision, null);

        assertThat(state.settings().maxBudget()).isEqualByComparingTo("150000");
        assertThat(state.settings().ancRequired()).isFalse();
        assertThat(state.settings().compatibility()).isNull();
        assertThat(state.settings().focus()).isEqualTo("가격");
        assertThat(state.settings().deferredOptionIds()).isEmpty();
        assertThat(state.confirmations()).isEmpty();
    }

    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {"anc, true", "null, false"})
    void initialStateCopiesDiscoveryConditions(String requirement, boolean anc) {
        var decision = earbuds(1);
        decision.updateDraft("이어폰", new DecisionContext(null, new BigDecimal("150000"), "KRW", null), now);
        var request = new DiscoveryRequest("intake-v2", null, List.of(), new BigDecimal("200000"), "Android",
                true, true, true, true, requirement == null ? null : Map.of(requirement, "required"));

        var state = Comparison.initial(decision, request);

        assertThat(state.settings().maxBudget()).isEqualByComparingTo("200000");
        assertThat(state.settings().ancRequired()).isEqualTo(anc);
        assertThat(state.settings().compatibility()).isEqualTo("Android");
        assertThat(state.settings().focus()).isEqualTo("가격");
        assertThat(state.settings().deferredOptionIds()).isEmpty();
        assertThat(state.confirmations()).isEmpty();
    }

    // snapshot

    @Test
    void snapshotCapturesCurrentResponseAsComparisonV2() {
        var comparison = new Comparison.Data(budgetOnly("1").settings(), List.of(), List.of());
        var context = new DecisionDtos.ContextData("출퇴근", BigDecimal.TEN, "KRW", "메모");
        var options = List.of(new DecisionDtos.OptionData(option, "A", null, null, null));
        var response = new DecisionDtos.DecisionResponse(UUID.randomUUID(), 4, "당시 제목", DecisionTypes.TemplateKey.EARBUDS,
                "earbuds-v1", DecisionTypes.DecisionStatus.DRAFT, context, options, List.of(), List.of(), List.of(),
                List.of(), List.of(), List.of(), null, now, now, null, List.of(), comparison,
                DecisionTypes.DecisionPhase.COMPARING, null, null, null, null, true);

        var snapshot = Comparison.Snapshot.capture(response, now.plusSeconds(5));

        assertThat(snapshot.schemaVersion()).isEqualTo("comparison-v2");
        assertThat(snapshot.capturedAt()).isEqualTo(now.plusSeconds(5));
        assertThat(snapshot.title()).isEqualTo("당시 제목");
        assertThat(snapshot.context()).isSameAs(context);
        assertThat(snapshot.options()).isSameAs(options);
        assertThat(snapshot.comparison()).isSameAs(comparison);
        assertThat(snapshot.productFacts()).isEmpty();
    }

    // Bean Validation

    private <T> List<String> violations(T value) {
        return validator.validate(value).stream().map(ConstraintViolation::getPropertyPath).map(Object::toString).sorted().toList();
    }

    /** docs/api-contract.md: 빈 예산은 제한 없음이며 양수 1억원 이하만 허용한다. */
    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {"null, true", "1, true", "100000000, true", "0, false", "-1, false", "100000001, false"})
    void budgetMustBePositiveAndAtMostOneHundredMillion(String budget, boolean valid) {
        var settings = new Comparison.Settings(budget == null ? null : new BigDecimal(budget), false, null, "가격", List.of());

        assertThat(violations(settings)).isEqualTo(valid ? List.of() : List.of("maxBudget"));
    }

    @Test
    void settingsRejectBlankFocusLongCompatibilityAndInvalidDeferredList() {
        var six = List.of(UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        var withNull = new ArrayList<UUID>();
        withNull.add(null);

        assertThat(violations(new Comparison.Settings(null, false, "a".repeat(40), "가격", six.subList(0, 5)))).isEmpty();
        assertThat(violations(new Comparison.Settings(null, false, "a".repeat(41), "가격", List.of()))).containsExactly("compatibility");
        assertThat(violations(new Comparison.Settings(null, false, null, " ", List.of()))).containsExactly("focus");
        assertThat(violations(new Comparison.Settings(null, false, null, null, List.of()))).containsExactly("focus");
        assertThat(violations(new Comparison.Settings(null, false, null, "가격", null))).containsExactly("deferredOptionIds");
        assertThat(violations(new Comparison.Settings(null, false, null, "가격", six))).containsExactly("deferredOptionIds");
        assertThat(violations(new Comparison.Settings(null, false, null, "가격", withNull))).containsExactly("deferredOptionIds[0].<list element>");
    }

    @Test
    void requestsValidateNestedSettingsAndConfirmationFields() {
        var valid = new Comparison.Settings(null, false, null, "가격", List.of());
        var invalid = new Comparison.Settings(BigDecimal.ZERO, false, null, "가격", List.of());

        assertThat(violations(new Comparison.UpdateRequest(0, valid))).isEmpty();
        assertThat(violations(new Comparison.UpdateRequest(0, null))).containsExactly("settings");
        assertThat(violations(new Comparison.UpdateRequest(0, invalid))).containsExactly("settings.maxBudget");

        assertThat(violations(new Comparison.ConfirmRequest(0, option, "anc", true, "a".repeat(1000), "u".repeat(2048)))).isEmpty();
        assertThat(violations(new Comparison.ConfirmRequest(0, option, "anc", null, null, null))).isEmpty();
        assertThat(violations(new Comparison.ConfirmRequest(0, null, " ", true, "a".repeat(1001), "u".repeat(2049))))
                .containsExactly("feature", "note", "optionId", "sourceUrl");
    }
}
