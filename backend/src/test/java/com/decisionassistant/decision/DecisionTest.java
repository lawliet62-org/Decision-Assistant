package com.decisionassistant.decision;

import com.decisionassistant.decision.DecisionTypes.ConstraintKind;
import com.decisionassistant.decision.DecisionTypes.ConstraintStatus;
import com.decisionassistant.decision.DecisionTypes.CriterionKind;
import com.decisionassistant.decision.DecisionTypes.DecisionStatus;
import com.decisionassistant.decision.DecisionTypes.EditMode;
import com.decisionassistant.decision.DecisionTypes.PreferenceDirection;
import com.decisionassistant.decision.DecisionTypes.ProcessingStatus;
import com.decisionassistant.decision.DecisionTypes.TemplateKey;
import com.decisionassistant.decision.DecisionTypes.ValueCertainty;
import com.decisionassistant.decision.DecisionTypes.ValueOrigin;
import com.decisionassistant.decision.DecisionTypes.VerificationStatus;
import com.decisionassistant.guidance.CandidateSuggestion;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Decision aggregate의 도메인 메서드를 Spring·DB 없이 검증한다. 전이 거절 규칙은 service가 담당한다. */
class DecisionTest {
    private static final Instant T0 = Instant.parse("2026-11-01T00:00:00Z");
    private static final Instant T1 = Instant.parse("2026-11-02T00:00:00Z");
    private static final Instant T2 = Instant.parse("2026-11-03T00:00:00Z");
    private static final Instant T3 = Instant.parse("2026-11-04T00:00:00Z");
    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-0000000000aa");

    private static Decision decision() {
        return new Decision(OWNER, "이어폰 비교", TemplateKey.EARBUDS, "earbuds-v1", T0);
    }

    private static Criterion price(Decision decision) {
        return decision.addCriterion(null, "가격", CriterionKind.NUMERIC_UTILITY, PreferenceDirection.LOWER_BETTER,
                BigDecimal.ONE, new BigDecimal("500000"), new BigDecimal("50000"), "KRW", true);
    }

    @Nested
    class Creation {
        @Test
        void startsAsDraftWithTemplateVersionAndEmptyRetentionState() {
            var decision = decision();

            assertThat(decision.id()).isNotNull();
            assertThat(decision.ownerUserId()).isEqualTo(OWNER);
            assertThat(decision.title()).isEqualTo("이어폰 비교");
            assertThat(decision.templateKey()).isEqualTo(TemplateKey.EARBUDS);
            assertThat(decision.templateVersion()).isEqualTo("earbuds-v1");
            assertThat(decision.status()).isEqualTo(DecisionStatus.DRAFT);
            assertThat(decision.processingStatus()).isEqualTo(ProcessingStatus.READY);
            assertThat(decision.version()).isZero();
            assertThat(decision.personalizationEnabled()).isTrue();
            assertThat(decision.archivedAt()).isNull();
            assertThat(decision.deletedAt()).isNull();
            assertThat(decision.editMode()).isNull();
            assertThat(decision.currentResolutionId()).isNull();
            assertThat(decision.revisionBaseId()).isNull();
            assertThat(decision.aiConsent()).isFalse();
            assertThat(decision.webConsent()).isFalse();
            assertThat(decision.createdAt()).isEqualTo(T0);
            assertThat(decision.updatedAt()).isEqualTo(T0);
            assertThat(decision.options()).isEmpty();
            assertThat(decision.criteria()).isEmpty();
            assertThat(decision.values()).isEmpty();
            assertThat(decision.constraints()).isEmpty();
            assertThat(decision.constraintResults()).isEmpty();
            assertThat(decision.context()).extracting(DecisionContext::intendedUse, DecisionContext::budget,
                    DecisionContext::currency, DecisionContext::notes).containsOnlyNulls();
        }

        @Test
        void eachDecisionGetsItsOwnIdentifier() {
            assertThat(decision().id()).isNotEqualTo(decision().id());
        }

        @Test
        void updateDraftReplacesTitleAndContextAndNullContextReadsAsEmpty() {
            var decision = decision();
            var context = new DecisionContext("출퇴근", new BigDecimal("200000"), "KRW", "메모");

            decision.updateDraft("새 제목", context, T1);

            assertThat(decision.title()).isEqualTo("새 제목");
            assertThat(decision.context()).isSameAs(context);
            assertThat(decision.updatedAt()).isEqualTo(T1);
            assertThat(decision.createdAt()).isEqualTo(T0);

            decision.updateDraft("새 제목", null, T2);
            assertThat(decision.context()).isNotNull();
            assertThat(decision.context().budget()).isNull();
            assertThat(decision.context().notes()).isNull();
        }
    }

    @Nested
    class GuidedIntake {
        @ParameterizedTest
        @CsvSource({"true, IMPORTING", "false, NEEDS_INPUT"})
        void webConsentDecidesWhetherImportingStarts(boolean webConsent, ProcessingStatus expected) {
            var decision = decision();

            decision.startGuidedIntake("가벼운 이어폰", true, webConsent, "policy-v3", T1);

            assertThat(decision.processingStatus()).isEqualTo(expected);
            assertThat(decision.intentText()).isEqualTo("가벼운 이어폰");
            assertThat(decision.aiConsent()).isTrue();
            assertThat(decision.webConsent()).isEqualTo(webConsent);
            assertThat(decision.consentPolicyVersion()).isEqualTo("policy-v3");
            assertThat(decision.updatedAt()).isEqualTo(T1);
        }

        @Test
        void processingStatusChangeTouchesUpdatedAtOnly() {
            var decision = decision();

            decision.processingStatus(ProcessingStatus.FAILED, T1);

            assertThat(decision.processingStatus()).isEqualTo(ProcessingStatus.FAILED);
            assertThat(decision.status()).isEqualTo(DecisionStatus.DRAFT);
            assertThat(decision.updatedAt()).isEqualTo(T1);
        }
    }

    @Nested
    class ImportedOption {
        /** 자동 이름은 DecisionService의 "후보 · host"와 "후보 제품"이다. */
        @ParameterizedTest
        @ValueSource(strings = {"후보 · example.com", "후보 제품", "", "  "})
        void automaticOrBlankNameIsReplacedByImportedTitle(String name) {
            var decision = decision();
            var option = decision.addOption(null, name, null, "https://example.com/p", null);

            decision.applyImportedOption(option.id(), "에어팟 프로 2", "발췌", T1);

            assertThat(decision.options().getFirst().name()).isEqualTo("에어팟 프로 2");
            assertThat(decision.updatedAt()).isEqualTo(T1);
        }

        @Test
        void userNamedOptionKeepsItsName() {
            var decision = decision();
            var option = decision.addOption(null, "내가 고른 이어폰", null, "https://example.com/p", null);

            decision.applyImportedOption(option.id(), "수집 제목", "발췌", T1);

            assertThat(decision.options().getFirst().name()).isEqualTo("내가 고른 이어폰");
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "   "})
        void blankImportedTitleDoesNotReplaceAutomaticName(String imported) {
            var decision = decision();
            var option = decision.addOption(null, "후보 제품", null, null, null);

            decision.applyImportedOption(option.id(), imported, "발췌", T1);
            decision.applyImportedOption(option.id(), null, "발췌", T1);

            assertThat(decision.options().getFirst().name()).isEqualTo("후보 제품");
        }

        @Test
        void sourceTextIsFilledOnlyWhenEmpty() {
            var decision = decision();
            var empty = decision.addOption(null, "후보 제품", null, null, " ");
            var filled = decision.addOption(null, "후보 제품", null, null, "사용자가 붙여 넣은 설명");

            decision.applyImportedOption(empty.id(), "A", "수집 발췌", T1);
            decision.applyImportedOption(filled.id(), "B", "수집 발췌", T1);

            assertThat(empty.sourceText()).isEqualTo("수집 발췌");
            assertThat(filled.sourceText()).isEqualTo("사용자가 붙여 넣은 설명");
        }

        @Test
        void unknownOptionChangesNoOption() {
            var decision = decision();
            var option = decision.addOption(null, "후보 제품", "설명", "https://example.com/p", null);

            decision.applyImportedOption(UUID.randomUUID(), "수집 제목", "발췌", T1);

            assertThat(option.name()).isEqualTo("후보 제품");
            assertThat(option.sourceText()).isNull();
            assertThat(option.description()).isEqualTo("설명");
            assertThat(option.sourceUrl()).isEqualTo("https://example.com/p");
        }
    }

    /** BR-AI-02: 수집·AI 값은 origin과 UNREVIEWED로 저장하고 USER·CONFIRMED 값은 자동 변경하지 않는다. */
    @Nested
    class GeneratedValues {
        private final Decision decision = decision();
        private final DecisionOption option = decision.addOption(null, "A", null, null, null);
        private final Criterion criterion = price(decision);

        private void generate(String value, ValueOrigin origin, String url) {
            decision.upsertGeneratedValue(option.id(), criterion.id(), new BigDecimal(value), null,
                    ValueCertainty.ESTIMATED, url, "자동 근거", origin);
        }

        @Test
        void newCombinationIsStoredWithOriginUnreviewedAndSource() {
            generate("120000", ValueOrigin.WEB_EXTRACTED, "https://example.com/spec");

            assertThat(decision.values()).singleElement().satisfies(value -> {
                assertThat(value.id()).isNotNull();
                assertThat(value.optionId()).isEqualTo(option.id());
                assertThat(value.criterionId()).isEqualTo(criterion.id());
                assertThat(value.numericValue()).isEqualByComparingTo("120000");
                assertThat(value.rating()).isNull();
                assertThat(value.certainty()).isEqualTo(ValueCertainty.ESTIMATED);
                assertThat(value.sourceUrl()).isEqualTo("https://example.com/spec");
                assertThat(value.sourceNote()).isEqualTo("자동 근거");
                assertThat(value.origin()).isEqualTo(ValueOrigin.WEB_EXTRACTED);
                assertThat(value.verificationStatus()).isEqualTo(VerificationStatus.UNREVIEWED);
            });
        }

        @Test
        void userEnteredValueIsNeverOverwritten() {
            var user = decision.addValue(null, option.id(), criterion.id(), new BigDecimal("100000"), null,
                    ValueCertainty.CONFIRMED, "https://user.example/receipt", "영수증");
            assertThat(user.origin()).isEqualTo(ValueOrigin.USER);
            assertThat(user.verificationStatus()).isEqualTo(VerificationStatus.CONFIRMED);

            generate("999999", ValueOrigin.WEB_EXTRACTED, "https://example.com/spec");
            generate("888888", ValueOrigin.AI_INFERRED, null);

            assertThat(decision.values()).singleElement().satisfies(value -> {
                assertThat(value).isSameAs(user);
                assertThat(value.numericValue()).isEqualByComparingTo("100000");
                assertThat(value.certainty()).isEqualTo(ValueCertainty.CONFIRMED);
                assertThat(value.sourceUrl()).isEqualTo("https://user.example/receipt");
                assertThat(value.sourceNote()).isEqualTo("영수증");
                assertThat(value.origin()).isEqualTo(ValueOrigin.USER);
                assertThat(value.verificationStatus()).isEqualTo(VerificationStatus.CONFIRMED);
            });
        }

        /** USER origin은 확인 상태와 무관하게 보호한다(BR-AI-02의 "USER 또는 CONFIRMED"). */
        @Test
        void userEnteredValueMarkedDisputedIsStillNotOverwritten() {
            var user = decision.addValue(null, option.id(), criterion.id(), new BigDecimal("100000"), null,
                    ValueCertainty.ESTIMATED, null, "직접 입력");
            assertThat(decision.confirmValue(user.id(), null, null, true, T1)).isTrue();
            assertThat(user.verificationStatus()).isEqualTo(VerificationStatus.DISPUTED);

            generate("999999", ValueOrigin.WEB_EXTRACTED, "https://example.com/spec");

            assertThat(decision.values()).singleElement().satisfies(value -> {
                assertThat(value.numericValue()).isEqualByComparingTo("100000");
                assertThat(value.sourceUrl()).isNull();
                assertThat(value.origin()).isEqualTo(ValueOrigin.USER);
                assertThat(value.verificationStatus()).isEqualTo(VerificationStatus.DISPUTED);
            });
        }

        @Test
        void generatedValueConfirmedByUserIsNeverOverwritten() {
            generate("120000", ValueOrigin.WEB_EXTRACTED, "https://example.com/spec");
            var id = decision.values().getFirst().id();
            assertThat(decision.confirmValue(id, null, null, false, T1)).isTrue();

            generate("999999", ValueOrigin.AI_INFERRED, "https://example.com/other");

            assertThat(decision.values()).singleElement().satisfies(value -> {
                assertThat(value.numericValue()).isEqualByComparingTo("120000");
                assertThat(value.sourceUrl()).isEqualTo("https://example.com/spec");
                assertThat(value.origin()).isEqualTo(ValueOrigin.WEB_EXTRACTED);
                assertThat(value.verificationStatus()).isEqualTo(VerificationStatus.CONFIRMED);
                assertThat(value.certainty()).isEqualTo(ValueCertainty.CONFIRMED);
            });
        }

        @Test
        void unreviewedGeneratedValueIsUpdatedInPlaceKeepingOneRowPerCombination() {
            generate("100000", ValueOrigin.WEB_EXTRACTED, "https://example.com/a");
            var id = decision.values().getFirst().id();

            generate("120000", ValueOrigin.AI_INFERRED, "https://example.com/b");

            assertThat(decision.values()).singleElement().satisfies(value -> {
                assertThat(value.id()).isEqualTo(id);
                assertThat(value.numericValue()).isEqualByComparingTo("120000");
                assertThat(value.sourceUrl()).isEqualTo("https://example.com/b");
                assertThat(value.origin()).isEqualTo(ValueOrigin.AI_INFERRED);
                assertThat(value.verificationStatus()).isEqualTo(VerificationStatus.UNREVIEWED);
            });
        }

        @Test
        void differentCriterionOfSameOptionIsASeparateCombination() {
            var rating = decision.addCriterion(null, "음질", CriterionKind.RATING_1_TO_5, PreferenceDirection.HIGHER_BETTER,
                    BigDecimal.ONE, null, null, null, true);
            decision.addValue(null, option.id(), criterion.id(), new BigDecimal("100000"), null,
                    ValueCertainty.CONFIRMED, null, null);

            decision.upsertGeneratedValue(option.id(), rating.id(), null, 4, ValueCertainty.ESTIMATED,
                    null, null, ValueOrigin.AI_INFERRED);

            assertThat(decision.values()).hasSize(2);
            assertThat(decision.values()).filteredOn(value -> value.criterionId().equals(rating.id()))
                    .singleElement().satisfies(value -> {
                        assertThat(value.rating()).isEqualTo(4);
                        assertThat(value.origin()).isEqualTo(ValueOrigin.AI_INFERRED);
                        assertThat(value.verificationStatus()).isEqualTo(VerificationStatus.UNREVIEWED);
                    });
            assertThat(decision.values()).filteredOn(value -> value.criterionId().equals(criterion.id()))
                    .singleElement().extracting(OptionValue::origin).isEqualTo(ValueOrigin.USER);
        }
    }

    @Nested
    class ValueConfirmation {
        private final Decision decision = decision();
        private final DecisionOption option = decision.addOption(null, "A", null, null, null);
        private final Criterion criterion = price(decision);

        private OptionValue generated(ValueOrigin origin) {
            decision.upsertGeneratedValue(option.id(), criterion.id(), new BigDecimal("120000"), 3,
                    ValueCertainty.ESTIMATED, "https://example.com/spec", "자동 근거", origin);
            return decision.values().getFirst();
        }

        @Test
        void unknownValueIsReportedAndChangesNothing() {
            var value = generated(ValueOrigin.WEB_EXTRACTED);

            assertThat(decision.confirmValue(UUID.randomUUID(), new BigDecimal("1"), 5, false, T1)).isFalse();

            assertThat(decision.updatedAt()).isEqualTo(T0);
            assertThat(value.numericValue()).isEqualByComparingTo("120000");
            assertThat(value.verificationStatus()).isEqualTo(VerificationStatus.UNREVIEWED);
            assertThat(value.certainty()).isEqualTo(ValueCertainty.ESTIMATED);
        }

        @ParameterizedTest
        @CsvSource({"false, CONFIRMED", "true, DISPUTED"})
        void confirmationKeepsOriginSourceAndValue(boolean disputed, VerificationStatus expected) {
            var value = generated(ValueOrigin.AI_INFERRED);

            assertThat(decision.confirmValue(value.id(), null, null, disputed, T1)).isTrue();

            assertThat(value.verificationStatus()).isEqualTo(expected);
            // 이의 제기된 값의 certainty와 평가 반영 방식은 아직 결정되지 않았으므로 확인한 값에서만 고정한다.
            if (!disputed) {
                assertThat(value.certainty()).isEqualTo(ValueCertainty.CONFIRMED);
            }
            assertThat(value.origin()).isEqualTo(ValueOrigin.AI_INFERRED);
            assertThat(value.numericValue()).isEqualByComparingTo("120000");
            assertThat(value.rating()).isEqualTo(3);
            assertThat(value.sourceUrl()).isEqualTo("https://example.com/spec");
            assertThat(value.sourceNote()).isEqualTo("자동 근거");
            assertThat(value.optionId()).isEqualTo(option.id());
            assertThat(value.criterionId()).isEqualTo(criterion.id());
            assertThat(decision.updatedAt()).isEqualTo(T1);
        }

        @Test
        void suppliedNumberAndRatingReplaceTheDraftValue() {
            var value = generated(ValueOrigin.WEB_EXTRACTED);

            decision.confirmValue(value.id(), new BigDecimal("99000"), 5, false, T1);

            assertThat(value.numericValue()).isEqualByComparingTo("99000");
            assertThat(value.rating()).isEqualTo(5);
            assertThat(value.verificationStatus()).isEqualTo(VerificationStatus.CONFIRMED);
            assertThat(value.origin()).isEqualTo(ValueOrigin.WEB_EXTRACTED);
        }
    }

    @Nested
    class Revision {
        private final UUID first = UUID.fromString("00000000-0000-0000-0000-000000000001");
        private final UUID second = UUID.fromString("00000000-0000-0000-0000-000000000002");

        private Decision completedAndArchived() {
            var decision = decision();
            decision.resolve(DecisionStatus.CHOSEN, T1);
            decision.recordResolution(first, true);
            decision.archive(true, T1);
            decision.personalization(false, T1);
            return decision;
        }

        @ParameterizedTest
        @EnumSource(EditMode.class)
        void beginningRevisionReopensDraftAndUnarchives(EditMode mode) {
            var decision = completedAndArchived();

            decision.beginRevision(mode, first, T2);

            assertThat(decision.status()).isEqualTo(DecisionStatus.DRAFT);
            assertThat(decision.editMode()).isEqualTo(mode);
            assertThat(decision.revisionBaseId()).isEqualTo(first);
            assertThat(decision.currentResolutionId()).isNull();
            assertThat(decision.archivedAt()).isNull();
            assertThat(decision.updatedAt()).isEqualTo(T2);
            assertThat(decision.deletedAt()).isNull();
            assertThat(decision.personalizationEnabled()).isFalse();
        }

        @Test
        void completingRevisionReleasesTemporaryRestoreState() {
            var decision = completedAndArchived();
            decision.beginRevision(EditMode.RECONSIDERATION, first, T2);
            decision.revisionDraft(snapshot(decision, DecisionStatus.CHOSEN));
            decision.revisionCandidates(List.of(new Decision.RevisionCandidateState(UUID.randomUUID(),
                    CandidateSuggestion.Status.ACCEPTED, UUID.randomUUID())));

            decision.recordResolution(second, true);

            assertThat(decision.currentResolutionId()).isEqualTo(second);
            assertThat(decision.editMode()).isNull();
            assertThat(decision.revisionBaseId()).isNull();
            assertThat(decision.revisionDraft()).isNull();
            assertThat(decision.revisionCandidates()).isNull();
        }

        @Test
        void incompleteResolutionKeepsRevisionState() {
            var decision = completedAndArchived();
            decision.beginRevision(EditMode.CORRECTION, first, T2);
            var draft = snapshot(decision, DecisionStatus.CHOSEN);
            decision.revisionDraft(draft);

            decision.recordResolution(second, false);

            assertThat(decision.currentResolutionId()).isEqualTo(second);
            assertThat(decision.editMode()).isEqualTo(EditMode.CORRECTION);
            assertThat(decision.revisionBaseId()).isEqualTo(first);
            assertThat(decision.revisionDraft()).isSameAs(draft);
        }

        @ParameterizedTest
        @EnumSource(value = DecisionStatus.class, names = {"CHOSEN", "DEFERRED", "ABANDONED"})
        void cancellingRevisionRestoresPreviousConclusionAndReleasesState(DecisionStatus previous) {
            var decision = decision();
            decision.resolve(previous, T1);
            decision.recordResolution(first, true);
            var draft = snapshot(decision, previous);
            decision.beginRevision(EditMode.RECONSIDERATION, first, T2);
            decision.revisionDraft(draft);
            decision.revisionCandidates(List.of());

            decision.cancelRevision(T3);

            assertThat(decision.status()).isEqualTo(previous);
            assertThat(decision.currentResolutionId()).isEqualTo(first);
            assertThat(decision.editMode()).isNull();
            assertThat(decision.revisionBaseId()).isNull();
            assertThat(decision.revisionDraft()).isNull();
            assertThat(decision.revisionCandidates()).isNull();
            assertThat(decision.updatedAt()).isEqualTo(T3);
        }

        @Test
        void revisionCandidatesAreCopiedAndReadOnly() {
            var decision = decision();
            var states = new ArrayList<Decision.RevisionCandidateState>();
            states.add(new Decision.RevisionCandidateState(UUID.randomUUID(), CandidateSuggestion.Status.PROPOSED, null));

            decision.revisionCandidates(states);
            states.clear();

            assertThat(decision.revisionCandidates()).hasSize(1);
            assertThatThrownBy(() -> decision.revisionCandidates().clear())
                    .isInstanceOf(UnsupportedOperationException.class);
        }

        private DecisionDtos.DecisionResponse snapshot(Decision decision, DecisionStatus status) {
            return new DecisionDtos.DecisionResponse(decision.id(), decision.version(), decision.title(),
                    decision.templateKey(), decision.templateVersion(), status, null, List.of(), List.of(),
                    List.of(), List.of(), List.of(), List.of(), List.of(), null, decision.createdAt(),
                    decision.updatedAt(), null, List.of(), null, DecisionTypes.phase(status),
                    DecisionTypes.result(status), null, first, null, decision.personalizationEnabled());
        }
    }

    /** BR-DELETE-01, ADR 0020: 보관·삭제·개인화는 진행 상태와 서로에게서 독립적이다. */
    @Nested
    class Retention {
        @Test
        void archiveKeepsStatusAndCanBeUndone() {
            var decision = decision();
            decision.resolve(DecisionStatus.ABANDONED, T1);

            decision.archive(true, T2);
            assertThat(decision.archivedAt()).isEqualTo(T2);
            assertThat(decision.status()).isEqualTo(DecisionStatus.ABANDONED);
            assertThat(decision.updatedAt()).isEqualTo(T2);

            decision.archive(false, T3);
            assertThat(decision.archivedAt()).isNull();
            assertThat(decision.status()).isEqualTo(DecisionStatus.ABANDONED);
            assertThat(decision.updatedAt()).isEqualTo(T3);
        }

        @Test
        void restoringFromTrashKeepsArchiveAndPersonalizationAsBeforeDeletion() {
            var decision = decision();
            decision.resolve(DecisionStatus.CHOSEN, T1);
            decision.archive(true, T1);
            decision.personalization(false, T1);

            decision.trash(T2);
            assertThat(decision.deletedAt()).isEqualTo(T2);
            assertThat(decision.archivedAt()).isEqualTo(T1);
            assertThat(decision.personalizationEnabled()).isFalse();
            assertThat(decision.status()).isEqualTo(DecisionStatus.CHOSEN);

            decision.restore(T3);
            assertThat(decision.deletedAt()).isNull();
            assertThat(decision.archivedAt()).isEqualTo(T1);
            assertThat(decision.personalizationEnabled()).isFalse();
            assertThat(decision.status()).isEqualTo(DecisionStatus.CHOSEN);
            assertThat(decision.updatedAt()).isEqualTo(T3);
        }

        @Test
        void personalizationToggleTouchesOnlyItsFlag() {
            var decision = decision();
            decision.resolve(DecisionStatus.DEFERRED, T1);

            decision.personalization(false, T2);
            assertThat(decision.personalizationEnabled()).isFalse();
            decision.personalization(true, T3);
            assertThat(decision.personalizationEnabled()).isTrue();

            assertThat(decision.status()).isEqualTo(DecisionStatus.DEFERRED);
            assertThat(decision.archivedAt()).isNull();
            assertThat(decision.deletedAt()).isNull();
            assertThat(decision.updatedAt()).isEqualTo(T3);
        }

        @ParameterizedTest
        @EnumSource(value = DecisionStatus.class, names = {"CHOSEN", "DEFERRED", "ABANDONED"})
        void resolveRecordsCompletedStatus(DecisionStatus status) {
            var decision = decision();

            decision.resolve(status, T1);

            assertThat(decision.status()).isEqualTo(status);
            assertThat(decision.updatedAt()).isEqualTo(T1);
        }

        @Test
        void comparisonStateIsStoredWithUpdatedAt() {
            var decision = decision();
            var state = new Comparison.State(new Comparison.Settings(null, false, null, "가격", List.of()), List.of());

            decision.comparisonState(state, T1);

            assertThat(decision.comparisonState()).isSameAs(state);
            assertThat(decision.updatedAt()).isEqualTo(T1);
        }
    }

    @Nested
    class DraftItems {
        @Test
        void childItemsKeepGivenIdentifierAndFields() {
            var decision = decision();
            var optionId = UUID.randomUUID();
            var criterionId = UUID.randomUUID();
            var constraintId = UUID.randomUUID();
            var resultId = UUID.randomUUID();

            var option = decision.addOption(optionId, "A", "설명", "https://example.com/a", "원문");
            var criterion = decision.addCriterion(criterionId, "가격", CriterionKind.NUMERIC_UTILITY,
                    PreferenceDirection.LOWER_BETTER, new BigDecimal("2"), new BigDecimal("500000"),
                    new BigDecimal("50000"), "KRW", false);
            var constraint = decision.addConstraint(constraintId, "최대 예산", ConstraintKind.NUMERIC_MAX,
                    criterionId, new BigDecimal("300000"), "KRW", "예산", true);
            var result = decision.addConstraintResult(resultId, optionId, constraintId, ConstraintStatus.FAIL, "초과");

            assertThat(option).extracting(DecisionOption::id, DecisionOption::name, DecisionOption::description,
                    DecisionOption::sourceUrl, DecisionOption::sourceText)
                    .containsExactly(optionId, "A", "설명", "https://example.com/a", "원문");
            assertThat(criterion).extracting(Criterion::id, Criterion::name, Criterion::kind, Criterion::direction,
                    Criterion::unit, Criterion::active)
                    .containsExactly(criterionId, "가격", CriterionKind.NUMERIC_UTILITY,
                            PreferenceDirection.LOWER_BETTER, "KRW", false);
            assertThat(criterion.weight()).isEqualByComparingTo("2");
            assertThat(criterion.worstAnchor()).isEqualByComparingTo("500000");
            assertThat(criterion.bestAnchor()).isEqualByComparingTo("50000");
            assertThat(constraint).extracting(DecisionConstraint::id, DecisionConstraint::name, DecisionConstraint::kind,
                    DecisionConstraint::criterionId, DecisionConstraint::unit, DecisionConstraint::description,
                    DecisionConstraint::active)
                    .containsExactly(constraintId, "최대 예산", ConstraintKind.NUMERIC_MAX, criterionId, "KRW", "예산", true);
            assertThat(constraint.threshold()).isEqualByComparingTo("300000");
            assertThat(result).extracting(ConstraintResult::id, ConstraintResult::optionId,
                    ConstraintResult::constraintId, ConstraintResult::status, ConstraintResult::note)
                    .containsExactly(resultId, optionId, constraintId, ConstraintStatus.FAIL, "초과");
            assertThat(decision.options()).containsExactly(option);
            assertThat(decision.criteria()).containsExactly(criterion);
            assertThat(decision.constraints()).containsExactly(constraint);
            assertThat(decision.constraintResults()).containsExactly(result);
        }

        @Test
        void missingChildIdentifiersAreGenerated() {
            var decision = decision();
            var first = decision.addOption(null, "A", null, null, null);
            var second = decision.addOption(null, "B", null, null, null);
            var criterion = price(decision);
            var constraint = decision.addConstraint(null, "필수", ConstraintKind.MANUAL, null, null, null, null, true);
            var value = decision.addValue(null, first.id(), criterion.id(), BigDecimal.ONE, null,
                    ValueCertainty.CONFIRMED, null, null);
            var result = decision.addConstraintResult(null, first.id(), constraint.id(), ConstraintStatus.PASS, null);

            assertThat(List.of(first.id(), second.id(), criterion.id(), constraint.id(), value.id(), result.id()))
                    .doesNotContainNull().doesNotHaveDuplicates();
        }

        @Test
        void exposedListsAreReadOnlySnapshots() {
            var decision = decision();
            var option = decision.addOption(null, "A", null, null, null);
            var options = decision.options();

            decision.addOption(null, "B", null, null, null);

            assertThat(options).containsExactly(option);
            assertThatThrownBy(() -> decision.options().add(option)).isInstanceOf(UnsupportedOperationException.class);
            assertThatThrownBy(() -> decision.criteria().clear()).isInstanceOf(UnsupportedOperationException.class);
            assertThatThrownBy(() -> decision.values().clear()).isInstanceOf(UnsupportedOperationException.class);
            assertThatThrownBy(() -> decision.constraints().clear()).isInstanceOf(UnsupportedOperationException.class);
            assertThatThrownBy(() -> decision.constraintResults().clear()).isInstanceOf(UnsupportedOperationException.class);
        }

        @Test
        void clearDraftItemsRemovesEveryChildCollection() {
            var decision = decision();
            var option = decision.addOption(null, "A", null, null, null);
            var criterion = price(decision);
            var constraint = decision.addConstraint(null, "필수", ConstraintKind.MANUAL, null, null, null, null, true);
            decision.addValue(null, option.id(), criterion.id(), BigDecimal.ONE, null, ValueCertainty.CONFIRMED, null, null);
            decision.addConstraintResult(null, option.id(), constraint.id(), ConstraintStatus.UNKNOWN, null);

            decision.clearDraftItems();

            assertThat(decision.options()).isEmpty();
            assertThat(decision.criteria()).isEmpty();
            assertThat(decision.values()).isEmpty();
            assertThat(decision.constraints()).isEmpty();
            assertThat(decision.constraintResults()).isEmpty();
        }
    }
}
