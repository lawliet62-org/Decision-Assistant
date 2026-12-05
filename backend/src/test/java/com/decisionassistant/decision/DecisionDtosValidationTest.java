package com.decisionassistant.decision;

import com.decisionassistant.decision.DecisionDtos.*;
import com.decisionassistant.decision.DecisionTypes.*;
import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** controller의 {@code @Valid}가 의존하는 요청 DTO 제약을 Spring 없이 고정한다. 위반은 400으로 응답한다. */
class DecisionDtosValidationTest {
    private static ValidatorFactory factory;
    private static Validator validator;
    private static final UUID ID = UUID.fromString("00000000-0000-0000-0000-000000000001");

    @BeforeAll
    static void setUp() {
        factory = Validation.buildDefaultValidatorFactory();
        validator = factory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        factory.close();
    }

    private static List<String> paths(Object value) {
        return validator.validate(value).stream().map(ConstraintViolation::getPropertyPath).map(Object::toString).sorted().toList();
    }

    private static String text(int length) {
        return "a".repeat(length);
    }

    private static <T> List<T> copies(int count, T item) {
        return new ArrayList<>(Collections.nCopies(count, item));
    }

    // 생성

    private static CreateDecisionRequest create(String title, String intent, List<String> urls, List<AddSourceRequest> sources) {
        return new CreateDecisionRequest(title, TemplateKey.EARBUDS, intent, urls, true, true, true, sources, null);
    }

    /** docs/api-contract.md: 제목은 최대 200자이며 초과하면 400이다. BR-EVD-01: URL은 최대 5개. */
    @Test
    void createRequestLimitsTitleIntentAndSources() {
        var url = "https://example.com/" + text(2048 - 20);
        assertThat(url).hasSize(2048);
        var source = new AddSourceRequest("https://example.com/a", "A");

        assertThat(paths(create(text(200), text(4000), copies(5, url), copies(5, source)))).isEmpty();
        assertThat(paths(create(null, null, null, null))).isEmpty();
        assertThat(paths(create(text(201), null, null, null))).containsExactly("title");
        assertThat(paths(create(null, text(4001), null, null))).containsExactly("intentText");
        assertThat(paths(create(null, null, copies(6, "https://example.com"), null))).containsExactly("sourceUrls");
        assertThat(paths(create(null, null, List.of(url + "x"), null))).containsExactly("sourceUrls[0].<list element>");
        assertThat(paths(create(null, null, null, copies(6, source)))).containsExactly("selectedSources");
        assertThat(paths(create(null, null, null, copies(1, null)))).containsExactly("selectedSources[0].<list element>");
        assertThat(paths(create(null, null, null, List.of(new AddSourceRequest(" ", text(201))))))
                .containsExactly("selectedSources[0].name", "selectedSources[0].url");
    }

    // 초안 갱신

    private static OptionData option(String name) {
        return new OptionData(ID, name, null, null, null);
    }

    private static UpdateDraftRequest draft(String title, ContextData context, List<OptionData> options,
                                            List<OptionValueData> values) {
        return new UpdateDraftRequest(1, title, context, options, List.of(), values, List.of(), List.of());
    }

    @Test
    void draftRequestRequiresTitleContextAndAtMostFiveOptions() {
        var context = new ContextData(null, null, null, null);

        assertThat(paths(draft(text(200), context, copies(5, option("A")), List.of()))).isEmpty();
        assertThat(paths(draft(" ", context, List.of(), List.of()))).containsExactly("title");
        assertThat(paths(draft(text(201), context, List.of(), List.of()))).containsExactly("title");
        assertThat(paths(draft("제목", null, List.of(), List.of()))).containsExactly("context");
        assertThat(paths(draft("제목", context, copies(6, option("A")), List.of()))).containsExactly("options");
        assertThat(paths(new UpdateDraftRequest(1, "제목", context, null, null, null, null, null)))
                .containsExactly("constraintResults", "constraints", "criteria", "options", "values");
    }

    @Test
    void draftRequestValidatesNestedItems() {
        var context = new ContextData(text(1001), null, "KRWX", null);
        var value = new OptionValueData(null, null, null, null, 0, null, null, null, null, null);

        assertThat(paths(draft("제목", context, List.of(option(" ")), List.of(value)))).containsExactly(
                "context.currency", "context.intendedUse", "options[0].name",
                "values[0].certainty", "values[0].criterionId", "values[0].optionId", "values[0].rating");
    }

    /** decision-comparison.md: rating은 1-5의 예상 만족도다. */
    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {"null, true", "1, true", "5, true", "0, false", "6, false"})
    void ratingIsBetweenOneAndFive(Integer rating, boolean valid) {
        var value = new OptionValueData(null, ID, ID, null, rating, ValueCertainty.CONFIRMED, null, null, null, null);
        var confirm = new ConfirmValueRequest(null, rating, null);

        assertThat(paths(value)).isEqualTo(valid ? List.of() : List.of("rating"));
        assertThat(paths(confirm)).isEqualTo(valid ? List.of() : List.of("rating"));
    }

    @Test
    void criterionConstraintAndResultRequireTheirKinds() {
        assertThat(paths(new CriterionData(null, "가격", CriterionKind.NUMERIC_UTILITY, PreferenceDirection.LOWER_BETTER,
                BigDecimal.ONE, null, null, text(30), true))).isEmpty();
        assertThat(paths(new CriterionData(null, " ", null, null, null, null, null, text(31), true)))
                .containsExactly("direction", "kind", "name", "unit", "weight");
        assertThat(paths(new ConstraintData(null, "예산", ConstraintKind.NUMERIC_MAX, null, null, null, null, true))).isEmpty();
        assertThat(paths(new ConstraintData(null, text(201), null, null, null, text(31), null, true)))
                .containsExactly("kind", "name", "unit");
        assertThat(paths(new ConstraintResultData(null, ID, ID, ConstraintStatus.UNKNOWN, null))).isEmpty();
        assertThat(paths(new ConstraintResultData(null, null, null, null, null)))
                .containsExactly("constraintId", "optionId", "status");
    }

    // 완료·정정·구매·회고

    @Test
    void resolutionRequestRequiresKindAndBoundsReasons() {
        assertThat(paths(new CreateResolutionRequest(ResolutionKind.DEFERRED, null, null, null))).isEmpty();
        assertThat(paths(new CreateResolutionRequest(ResolutionKind.CHOSEN, ID, "메모", 3L,
                copies(8, "budget"), text(40)))).isEmpty();
        assertThat(paths(new CreateResolutionRequest(null, null, null, null))).containsExactly("kind");
        assertThat(paths(new CreateResolutionRequest(ResolutionKind.CHOSEN, ID, null, 3L, copies(9, "budget"), null)))
                .containsExactly("reasonIds");
        assertThat(paths(new CreateResolutionRequest(ResolutionKind.CHOSEN, ID, null, 3L, List.of(" "), text(41))))
                .containsExactly("primaryReasonId", "reasonIds[0].<list element>");
    }

    /** BR-DEC-02: 정정·재검토와 그 완료·취소·구매 기록에는 최신 expectedVersion이 필수다. */
    @ParameterizedTest
    @CsvSource(nullValues = "null", value = {"null, false", "-1, false", "0, true", "7, true"})
    void versionedRequestsRequireNonNegativeExpectedVersion(Long version, boolean valid) {
        var expected = valid ? List.<String>of() : List.of("expectedVersion");

        assertThat(paths(new BeginRevisionRequest(version, EditMode.CORRECTION, true))).isEqualTo(expected);
        assertThat(paths(new VersionRequest(version))).isEqualTo(expected);
        assertThat(paths(new PurchaseRequest(version, ID, Resolution.PurchaseStatus.PURCHASED))).isEqualTo(expected);
    }

    @Test
    void revisionAndPurchaseRequireModeTargetAndStatus() {
        assertThat(paths(new BeginRevisionRequest(0L, null))).containsExactly("mode");
        assertThat(new BeginRevisionRequest(0L, EditMode.RECONSIDERATION).notPurchased()).isNull();
        assertThat(paths(new PurchaseRequest(0L, null, null))).containsExactly("resolutionId", "status");
    }

    @ParameterizedTest
    @CsvSource({"1, true", "5, true", "0, false", "6, false"})
    void outcomeSatisfactionIsBetweenOneAndFive(int satisfaction, boolean valid) {
        var request = new CreateOutcomeRequest(satisfaction, ExpectationStatus.MET, null, null, null, null);

        assertThat(paths(request)).isEqualTo(valid ? List.of() : List.of("satisfaction"));
    }

    @Test
    void outcomeRequiresExpectationStatusAndShortConstructorLeavesLinkEmpty() {
        var request = new CreateOutcomeRequest(3, null, "메모", true, null, null);

        assertThat(paths(request)).containsExactly("expectationStatus");
        assertThat(request.resolutionId()).isNull();
        assertThat(request.expectedVersion()).isNull();
    }

    // guided 입력

    @ParameterizedTest
    @ValueSource(strings = {"", "  "})
    void guidedInputsRejectBlankText(String blank) {
        assertThat(paths(new AddSourceRequest(blank, null))).containsExactly("url");
        assertThat(paths(new AnswerQuestionRequest(blank))).containsExactly("answer");
    }

    @Test
    void guidedInputsBoundLengthAndRequireAction() {
        assertThat(paths(new AddSourceRequest(text(2048), text(200)))).isEmpty();
        assertThat(paths(new AddSourceRequest(text(2049), text(201)))).containsExactly("name", "url");
        assertThat(paths(new AnswerQuestionRequest(text(2000)))).isEmpty();
        assertThat(paths(new AnswerQuestionRequest(text(2001)))).containsExactly("answer");
        assertThat(paths(new UpdateSuggestionRequest(null))).containsExactly("action");
        assertThat(paths(new UpdateSuggestionRequest("ACCEPT"))).isEmpty();
    }
}
