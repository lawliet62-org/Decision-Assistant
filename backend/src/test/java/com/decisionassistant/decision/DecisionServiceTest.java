package com.decisionassistant.decision;

import com.decisionassistant.ai.AiDataPolicy;
import com.decisionassistant.common.ConflictException;
import com.decisionassistant.common.InvalidDecisionException;
import com.decisionassistant.common.NotFoundException;
import com.decisionassistant.decision.DecisionDtos.BeginRevisionRequest;
import com.decisionassistant.decision.DecisionDtos.ConfirmValueRequest;
import com.decisionassistant.decision.DecisionDtos.ConstraintData;
import com.decisionassistant.decision.DecisionDtos.ConstraintResultData;
import com.decisionassistant.decision.DecisionDtos.ContextData;
import com.decisionassistant.decision.DecisionDtos.CreateOutcomeRequest;
import com.decisionassistant.decision.DecisionDtos.CreateResolutionRequest;
import com.decisionassistant.decision.DecisionDtos.CriterionData;
import com.decisionassistant.decision.DecisionDtos.OptionData;
import com.decisionassistant.decision.DecisionDtos.OptionValueData;
import com.decisionassistant.decision.DecisionDtos.PurchaseRequest;
import com.decisionassistant.decision.DecisionDtos.UpdateDraftRequest;
import com.decisionassistant.decision.DecisionDtos.VersionRequest;
import com.decisionassistant.decision.DecisionTypes.ConstraintKind;
import com.decisionassistant.decision.DecisionTypes.ConstraintStatus;
import com.decisionassistant.decision.DecisionTypes.CriterionKind;
import com.decisionassistant.decision.DecisionTypes.DecisionStatus;
import com.decisionassistant.decision.DecisionTypes.EditMode;
import com.decisionassistant.decision.DecisionTypes.ExpectationStatus;
import com.decisionassistant.decision.DecisionTypes.PreferenceDirection;
import com.decisionassistant.decision.DecisionTypes.ResolutionKind;
import com.decisionassistant.decision.DecisionTypes.TemplateKey;
import com.decisionassistant.decision.DecisionTypes.ValueCertainty;
import com.decisionassistant.decision.DecisionTypes.ValueOrigin;
import com.decisionassistant.decision.DecisionTypes.VerificationStatus;
import com.decisionassistant.evaluation.ReadinessAnalyzer;
import com.decisionassistant.guidance.CandidateSuggestionRepository;
import com.decisionassistant.guidance.DecisionQuestionRepository;
import com.decisionassistant.guidance.DiscoveryService;
import com.decisionassistant.guidance.EvidenceImportRepository;
import com.decisionassistant.guidance.ProductDiscoveryRepository;
import com.decisionassistant.guidance.PublicUrlPolicy;
import com.decisionassistant.guidance.WebProperties;
import com.decisionassistant.identity.CurrentUser;
import com.decisionassistant.identity.CurrentUserProvider;
import com.decisionassistant.notification.OutcomeReminder;
import com.decisionassistant.notification.OutcomeReminderRepository;
import com.decisionassistant.preference.PreferenceMemory;
import com.decisionassistant.preference.PreferenceMemoryRepository;
import com.decisionassistant.template.DecisionTemplateFactory;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * DecisionService의 상태·version·참조 검증 분기를 DB 없이 검증한다. HTTP 상태 매핑·rollback·소유자 격리는
 * {@code DecisionApiIntegrationTest}가 대표 경로로 확인한다. 새 Decision의 JPA version은 0이다.
 */
class DecisionServiceTest {
    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
    private static final Instant T0 = Instant.parse("2026-11-01T00:00:00Z");

    private final DecisionRepository decisions = mock(DecisionRepository.class);
    private final ResolutionRepository resolutions = mock(ResolutionRepository.class);
    private final OutcomeCheckInRepository outcomes = mock(OutcomeCheckInRepository.class);
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final CandidateSuggestionRepository candidates = mock(CandidateSuggestionRepository.class);
    private final PreferenceMemoryRepository preferences = mock(PreferenceMemoryRepository.class);
    private final OutcomeReminderRepository reminders = mock(OutcomeReminderRepository.class);
    private DecisionService service;
    private Decision decision;

    @BeforeEach
    void setUp() {
        service = new DecisionService(decisions, resolutions, outcomes, mock(DecisionTemplateFactory.class), currentUser,
                mock(EvidenceImportRepository.class), mock(DecisionQuestionRepository.class), candidates, preferences, reminders,
                mock(PublicUrlPolicy.class), mock(ReadinessAnalyzer.class), new WebProperties(false, null, null, null),
                mock(AiDataPolicy.class), mock(DiscoveryService.class), mock(ProductDiscoveryRepository.class));
        when(currentUser.current()).thenReturn(new CurrentUser(OWNER, "owner@example.com", "Owner"));
        decision = new Decision(OWNER, "노트북 비교", TemplateKey.LAPTOP, "laptop-v1", T0);
        when(decisions.findByIdAndOwnerUserId(decision.id(), OWNER)).thenReturn(Optional.of(decision));
        when(decisions.lockByIdAndOwner(decision.id(), OWNER)).thenReturn(Optional.of(decision));
        when(resolutions.save(any())).thenAnswer(call -> call.getArgument(0));
        when(outcomes.save(any())).thenAnswer(call -> call.getArgument(0));
    }

    private DecisionOption option(String name) {
        return decision.addOption(null, name, null, null, null);
    }

    private Criterion criterion() {
        return decision.addCriterion(null, "성능", CriterionKind.RATING_1_TO_5, PreferenceDirection.NOT_APPLICABLE,
                BigDecimal.ONE, null, null, null, true);
    }

    private DecisionConstraint constraint() {
        return decision.addConstraint(null, "필수 포트", ConstraintKind.BOOLEAN_REQUIRED, null, null, null, null, true);
    }

    /** 완료 기록 하나를 가진 완료 상태로 만든다. */
    private Resolution complete(DecisionStatus status) {
        var kind = ResolutionKind.valueOf(status.name());
        var resolution = new Resolution(decision.id(), kind, null, "기록", T0);
        decision.resolve(status, T0);
        decision.recordResolution(resolution.id(), true);
        when(resolutions.findById(resolution.id())).thenReturn(Optional.of(resolution));
        return resolution;
    }

    private UpdateDraftRequest draft(long version, String currency, List<OptionValueData> values, List<ConstraintResultData> results) {
        return new UpdateDraftRequest(version, "바뀐 제목", new ContextData("개발", null, currency, null),
                decision.options().stream().map(o -> new OptionData(o.id(), o.name(), null, null, null)).toList(),
                decision.criteria().stream().map(c -> new CriterionData(c.id(), c.name(), c.kind(), c.direction(), c.weight(),
                        c.worstAnchor(), c.bestAnchor(), c.unit(), c.active())).toList(),
                values,
                decision.constraints().stream().map(c -> new ConstraintData(c.id(), c.name(), c.kind(), c.criterionId(),
                        c.threshold(), c.unit(), c.description(), c.active())).toList(),
                results);
    }

    private static OptionValueData value(UUID optionId, UUID criterionId) {
        return new OptionValueData(null, optionId, criterionId, null, 3, ValueCertainty.CONFIRMED, null, null, null, null);
    }

    @Nested
    class UpdateDraft {
        @Test
        void staleVersionIsRejectedBeforeAnyChange() {
            assertThatThrownBy(() -> service.update(decision.id(), draft(1, "krw", List.of(), List.of())))
                    .isInstanceOf(ConflictException.class);
            assertThat(decision.title()).isEqualTo("노트북 비교");
            verify(decisions, never()).flush();
        }

        @ParameterizedTest
        @EnumSource(value = DecisionStatus.class, names = {"CHOSEN", "DEFERRED", "ABANDONED"})
        void completedDecisionCannotBeEditedDirectly(DecisionStatus status) {
            complete(status);
            assertThatThrownBy(() -> service.update(decision.id(), draft(0, "KRW", List.of(), List.of())))
                    .isInstanceOf(ConflictException.class).hasMessageContaining("draft를 수정할 수 없습니다");
            assertThat(decision.title()).isEqualTo("노트북 비교");
        }

        @Test
        void valuesMustReferenceCurrentOptionAndCriterion() {
            var option = option("A"); var criterion = criterion();
            var foreignOption = UUID.randomUUID();
            var request = draft(0, "KRW", List.of(value(foreignOption, criterion.id()), value(option.id(), UUID.randomUUID())), List.of());
            assertThatThrownBy(() -> service.update(decision.id(), request))
                    .isInstanceOfSatisfying(InvalidDecisionException.class, error -> assertThat(error.violations())
                            .containsExactly("OptionValue가 현재 Option/Criterion을 참조해야 합니다.",
                                    "OptionValue가 현재 Option/Criterion을 참조해야 합니다."));
            assertThat(decision.values()).isEmpty();
        }

        @Test
        void oneValuePerOptionAndCriterion() {
            var option = option("A"); var criterion = criterion();
            var request = draft(0, "KRW", List.of(value(option.id(), criterion.id()), value(option.id(), criterion.id())), List.of());
            assertThatThrownBy(() -> service.update(decision.id(), request))
                    .isInstanceOfSatisfying(InvalidDecisionException.class, error -> assertThat(error.violations())
                            .containsExactly("같은 Option과 Criterion에는 값이 하나만 존재할 수 있습니다."));
            assertThat(decision.values()).isEmpty();
        }

        @Test
        void constraintResultsMustReferenceCurrentItemsOnce() {
            var option = option("A"); var constraint = constraint();
            var result = new ConstraintResultData(null, option.id(), constraint.id(), ConstraintStatus.PASS, null);
            var unknown = new ConstraintResultData(null, option.id(), UUID.randomUUID(), ConstraintStatus.PASS, null);
            assertThatThrownBy(() -> service.update(decision.id(), draft(0, "KRW", List.of(), List.of(result, result, unknown))))
                    .isInstanceOfSatisfying(InvalidDecisionException.class, error -> assertThat(error.violations())
                            .containsExactly("같은 Option과 Constraint에는 결과가 하나만 존재할 수 있습니다.",
                                    "ConstraintResult가 현재 Option/Constraint를 참조해야 합니다."));
            assertThat(decision.constraintResults()).isEmpty();
        }

        @Test
        void duplicateChildIdsAreRejected() {
            var option = option("A");
            var duplicated = new OptionData(option.id(), "A", null, null, null);
            var request = new UpdateDraftRequest(0, "제목", new ContextData(null, null, null, null), List.of(duplicated, duplicated),
                    List.of(), List.of(), List.of(), List.of());
            assertThatThrownBy(() -> service.update(decision.id(), request))
                    .isInstanceOfSatisfying(InvalidDecisionException.class, error -> assertThat(error.violations())
                            .containsExactly("중복된 child id가 있습니다."));
        }

        @ParameterizedTest
        @CsvSource(nullValues = "NULL", value = {"krw, KRW", "'  ', NULL", "NULL, NULL"})
        void savesWithNormalizedCurrencyAndAssignsIdsToNewValues(String currency, String expected) {
            var option = option("A"); var criterion = criterion();
            var response = service.update(decision.id(), draft(0, currency, List.of(value(option.id(), criterion.id())), List.of()));
            assertThat(response.title()).isEqualTo("바뀐 제목");
            assertThat(response.context().currency()).isEqualTo(expected);
            assertThat(response.values()).singleElement().satisfies(saved -> {
                assertThat(saved.id()).isNotNull();
                assertThat(saved.optionId()).isEqualTo(option.id());
            });
            verify(decisions).flush();
        }
    }

    @Nested
    class Resolve {
        @Test
        void chosenRequiresAnOptionOfThisDecision() {
            option("A");
            for (var selected : new UUID[]{null, UUID.randomUUID()}) {
                assertThatThrownBy(() -> service.resolve(decision.id(),
                        new CreateResolutionRequest(ResolutionKind.CHOSEN, selected, null, 0L)))
                        .isInstanceOfSatisfying(InvalidDecisionException.class, error -> assertThat(error.violations())
                                .containsExactly("CHOSEN resolution에는 Decision의 selectedOptionId가 필요합니다."));
            }
            verify(resolutions, never()).save(any());
            assertThat(decision.status()).isEqualTo(DecisionStatus.DRAFT);
        }

        @ParameterizedTest
        @EnumSource(value = ResolutionKind.class, names = {"DEFERRED", "ABANDONED"})
        void deferredAndAbandonedCannotSelectAnOption(ResolutionKind kind) {
            var option = option("A");
            assertThatThrownBy(() -> service.resolve(decision.id(), new CreateResolutionRequest(kind, option.id(), null, 0L)))
                    .isInstanceOfSatisfying(InvalidDecisionException.class, error -> assertThat(error.violations())
                            .containsExactly("DEFERRED/ABANDONED resolution에는 selectedOptionId를 지정하지 않습니다."));
            verify(resolutions, never()).save(any());
        }

        @Test
        void staleVersionIsRejected() {
            assertThatThrownBy(() -> service.resolve(decision.id(),
                    new CreateResolutionRequest(ResolutionKind.ABANDONED, null, null, 1L)))
                    .isInstanceOf(ConflictException.class);
            verify(resolutions, never()).save(any());
        }

        @Test
        void revisionRequiresExpectedVersion() {
            var base = complete(DecisionStatus.ABANDONED);
            decision.beginRevision(EditMode.RECONSIDERATION, base.id(), T0);
            assertThatThrownBy(() -> service.resolve(decision.id(),
                    new CreateResolutionRequest(ResolutionKind.ABANDONED, null, null, null)))
                    .isInstanceOf(ConflictException.class).hasMessageContaining("최신 version");
            verify(resolutions, never()).save(any());
        }

        @ParameterizedTest
        @EnumSource(ResolutionKind.class)
        void recordsStatusAndCurrentResolutionForEachKind(ResolutionKind kind) {
            var option = option("A");
            var result = service.resolve(decision.id(), new CreateResolutionRequest(kind,
                    kind == ResolutionKind.CHOSEN ? option.id() : null, "이유", null));
            assertThat(decision.status()).isEqualTo(DecisionStatus.valueOf(kind.name()));
            assertThat(decision.currentResolutionId()).isEqualTo(result.id());
            assertThat(result.kind()).isEqualTo(kind);
            assertThat(result.editMode()).isNull();
            assertThat(result.comparisonSnapshot().schemaVersion()).isEqualTo("comparison-v2");
            assertThat(result.purchaseStatus()).isEqualTo(Resolution.PurchaseStatus.UNRECORDED);
        }
    }

    @Nested
    class BeginRevision {
        @Test
        void draftCannotStartARevision() {
            assertThatThrownBy(() -> service.beginRevision(decision.id(), new BeginRevisionRequest(0L, EditMode.CORRECTION, true)))
                    .isInstanceOf(ConflictException.class).hasMessageContaining("완료된 결정만");
        }

        @Test
        void completedDecisionWithoutResolutionCannotStartARevision() {
            decision.resolve(DecisionStatus.ABANDONED, T0);
            assertThatThrownBy(() -> service.beginRevision(decision.id(), new BeginRevisionRequest(0L, EditMode.CORRECTION, true)))
                    .isInstanceOf(ConflictException.class).hasMessageContaining("완료 기록을 찾을 수 없습니다");
        }

        @ParameterizedTest
        @EnumSource(EditMode.class)
        void purchasedChoiceCannotBeRevisedInEitherMode(EditMode mode) {
            complete(DecisionStatus.CHOSEN).purchase(Resolution.PurchaseStatus.PURCHASED, T0);
            assertThatThrownBy(() -> service.beginRevision(decision.id(), new BeginRevisionRequest(0L, mode, true)))
                    .isInstanceOf(ConflictException.class).hasMessageContaining("구매한 선택");
            assertThat(decision.editMode()).isNull();
        }

        @ParameterizedTest
        @NullSource
        @ValueSource(booleans = false)
        void notPurchasedMustBeConfirmed(Boolean notPurchased) {
            complete(DecisionStatus.CHOSEN);
            assertThatThrownBy(() -> service.beginRevision(decision.id(), new BeginRevisionRequest(0L, EditMode.RECONSIDERATION, notPurchased)))
                    .isInstanceOf(ConflictException.class).hasMessageContaining("구매하지 않았는지");
            assertThat(decision.editMode()).isNull();
            assertThat(decision.status()).isEqualTo(DecisionStatus.CHOSEN);
        }

        @Test
        void skipsOnlyPendingAndSentRemindersAndReopensDraft() {
            var base = complete(DecisionStatus.CHOSEN);
            var pending = new OutcomeReminder(decision.id(), T0, OutcomeReminder.Channel.EMAIL, T0);
            var sent = new OutcomeReminder(decision.id(), T0, OutcomeReminder.Channel.EMAIL, T0);
            sent.sent("message", T0);
            var completed = new OutcomeReminder(decision.id(), T0, OutcomeReminder.Channel.IN_APP, T0);
            completed.complete();
            when(reminders.findByDecisionIdOrderByDueAtAsc(decision.id())).thenReturn(List.of(pending, sent, completed));

            var response = service.beginRevision(decision.id(), new BeginRevisionRequest(0L, EditMode.RECONSIDERATION, true));

            assertThat(List.of(pending.status(), sent.status(), completed.status())).containsExactly(
                    OutcomeReminder.Status.SKIPPED, OutcomeReminder.Status.SKIPPED, OutcomeReminder.Status.COMPLETED);
            assertThat(response.status()).isEqualTo(DecisionStatus.DRAFT);
            assertThat(response.editMode()).isEqualTo(EditMode.RECONSIDERATION);
            assertThat(response.revisionBaseId()).isEqualTo(base.id());
            assertThat(decision.revisionDraft().status()).isEqualTo(DecisionStatus.CHOSEN);
        }
    }

    @Nested
    class Purchase {
        @ParameterizedTest
        @CsvSource({"stale", "notChosen", "otherResolution", "noResolution"})
        void requiresTheLatestChosenResolution(String scenario) {
            var resolutionId = UUID.randomUUID();
            var version = 0L;
            switch (scenario) {
                case "stale" -> { resolutionId = complete(DecisionStatus.CHOSEN).id(); version = 1L; }
                case "notChosen" -> resolutionId = complete(DecisionStatus.ABANDONED).id();
                case "otherResolution" -> complete(DecisionStatus.CHOSEN);
                default -> decision.resolve(DecisionStatus.CHOSEN, T0);
            }
            var request = new PurchaseRequest(version, resolutionId, Resolution.PurchaseStatus.PLANNED);
            assertThatThrownBy(() -> service.purchase(decision.id(), request))
                    .isInstanceOf(ConflictException.class).hasMessageContaining("현재 제품 선택");
            verify(decisions, never()).flush();
        }

        @ParameterizedTest
        @EnumSource(Resolution.PurchaseStatus.class)
        void purchasedRecordCannotChange(Resolution.PurchaseStatus next) {
            var resolution = complete(DecisionStatus.CHOSEN);
            resolution.purchase(Resolution.PurchaseStatus.PURCHASED, T0);
            assertThatThrownBy(() -> service.purchase(decision.id(), new PurchaseRequest(0L, resolution.id(), next)))
                    .isInstanceOf(ConflictException.class).hasMessageContaining("변경할 수 없습니다");
            assertThat(resolution.purchaseStatus()).isEqualTo(Resolution.PurchaseStatus.PURCHASED);
            assertThat(resolution.purchaseRecordedAt()).isEqualTo(T0);
        }

        @Test
        void recordsPlannedThenNotPurchasedWithServerTime() {
            var resolution = complete(DecisionStatus.CHOSEN);
            var before = Instant.now();
            service.purchase(decision.id(), new PurchaseRequest(0L, resolution.id(), Resolution.PurchaseStatus.PLANNED));
            service.purchase(decision.id(), new PurchaseRequest(0L, resolution.id(), Resolution.PurchaseStatus.NOT_PURCHASED));
            assertThat(resolution.purchaseStatus()).isEqualTo(Resolution.PurchaseStatus.NOT_PURCHASED);
            assertThat(resolution.purchaseRecordedAt()).isAfterOrEqualTo(before);
            assertThat(decision.updatedAt()).isAfterOrEqualTo(before);
        }
    }

    @Nested
    class CancelRevision {
        @Test
        void rejectsStaleVersionAndDecisionsWithoutARevisionInProgress() {
            assertThatThrownBy(() -> service.cancelRevision(decision.id(), new VersionRequest(0L)))
                    .isInstanceOf(ConflictException.class).hasMessageContaining("취소할 재검토");
            complete(DecisionStatus.CHOSEN);
            service.beginRevision(decision.id(), new BeginRevisionRequest(0L, EditMode.RECONSIDERATION, true));
            assertThatThrownBy(() -> service.cancelRevision(decision.id(), new VersionRequest(1L)))
                    .isInstanceOf(ConflictException.class);
            assertThat(decision.editMode()).isEqualTo(EditMode.RECONSIDERATION);
            assertThat(decision.status()).isEqualTo(DecisionStatus.DRAFT);
        }

        @Test
        void revisionStartedWithoutASavedDraftCannotBeCancelled() {
            var base = complete(DecisionStatus.CHOSEN);
            // 복원본 저장 이전 버전에서 시작한 재검토를 재현한다.
            decision.beginRevision(EditMode.RECONSIDERATION, base.id(), T0);
            assertThatThrownBy(() -> service.cancelRevision(decision.id(), new VersionRequest(0L)))
                    .isInstanceOf(ConflictException.class);
            assertThat(decision.editMode()).isEqualTo(EditMode.RECONSIDERATION);
        }

        @Test
        void cancellingRestoresSavedTitleStatusAndBaseResolution() {
            var base = complete(DecisionStatus.DEFERRED);
            service.beginRevision(decision.id(), new BeginRevisionRequest(0L, EditMode.RECONSIDERATION, true));
            decision.updateDraft("검토 중 제목", decision.context(), T0);
            var response = service.cancelRevision(decision.id(), new VersionRequest(0L));
            assertThat(response.title()).isEqualTo("노트북 비교");
            assertThat(response.status()).isEqualTo(DecisionStatus.DEFERRED);
            assertThat(response.editMode()).isNull();
            assertThat(response.revisionBaseId()).isNull();
            assertThat(decision.currentResolutionId()).isEqualTo(base.id());
            assertThat(decision.revisionDraft()).isNull();
        }
    }

    @Nested
    class AddOutcome {
        private CreateOutcomeRequest outcome(UUID resolutionId, Long version, String workedWell, String disappointedBy) {
            return new CreateOutcomeRequest(4, ExpectationStatus.MET, null, true, workedWell, disappointedBy, resolutionId, version);
        }

        @Test
        void requiresLatestVersionAndCompletedDecisionWithResolution() {
            assertThatThrownBy(() -> service.addOutcome(decision.id(), outcome(null, null, null, null)))
                    .isInstanceOf(ConflictException.class).hasMessageContaining("완료된 결정에만");
            decision.resolve(DecisionStatus.CHOSEN, T0);
            assertThatThrownBy(() -> service.addOutcome(decision.id(), outcome(null, null, null, null)))
                    .isInstanceOf(ConflictException.class).hasMessageContaining("완료 기록을 찾을 수 없습니다");
            var resolution = complete(DecisionStatus.CHOSEN);
            assertThatThrownBy(() -> service.addOutcome(decision.id(), outcome(resolution.id(), 1L, null, null)))
                    .isInstanceOf(ConflictException.class).hasMessageContaining("최신 기록");
            assertThatThrownBy(() -> service.addOutcome(decision.id(), outcome(UUID.randomUUID(), 0L, null, null)))
                    .isInstanceOf(ConflictException.class).hasMessageContaining("회고 대상 결정이 변경");
            verify(outcomes, never()).save(any());
        }

        @ParameterizedTest
        @CsvSource(nullValues = "NULL", value = {"NULL, 0", "RESOLUTION, NULL"})
        void revisedResolutionRequiresTargetAndVersion(String target, Long version) {
            var resolution = complete(DecisionStatus.CHOSEN);
            resolution.revision(EditMode.RECONSIDERATION, UUID.randomUUID());
            var request = outcome(target == null ? null : resolution.id(), version, null, null);
            assertThatThrownBy(() -> service.addOutcome(decision.id(), request))
                    .isInstanceOf(ConflictException.class).hasMessageContaining("대상 기록과 최신 version");
            verify(outcomes, never()).save(any());
        }

        @ParameterizedTest
        @EnumSource(value = DecisionStatus.class, names = {"DEFERRED", "ABANDONED"})
        void notPurchasedOutcomesNeverProposeProductMemories(DecisionStatus status) {
            var resolution = complete(status);
            var saved = service.addOutcome(decision.id(), outcome(resolution.id(), 0L, "배터리", "무게"));
            assertThat(saved.resolutionId()).isEqualTo(resolution.id());
            verifyNoInteractions(preferences);
        }

        @Test
        void chosenOutcomeProposesMemoriesForWhatWorkedAndWhatDisappointed() {
            var resolution = complete(DecisionStatus.CHOSEN);
            var saved = service.addOutcome(decision.id(), outcome(null, null, "배터리", "무게"));
            var captor = ArgumentCaptor.forClass(PreferenceMemory.class);
            verify(preferences, times(2)).save(captor.capture());
            assertThat(captor.getAllValues()).extracting(PreferenceMemory::criterionName, PreferenceMemory::strength,
                            PreferenceMemory::statement, PreferenceMemory::templateKey, PreferenceMemory::sourceOutcomeId)
                    .containsExactly(
                            org.assertj.core.groups.Tuple.tuple("배터리", 3, "‘배터리’을 중요하게 본 선택이 실제 사용에서 잘 맞았습니다.",
                                    TemplateKey.LAPTOP, saved.id()),
                            org.assertj.core.groups.Tuple.tuple("무게", 2, "다음 노트북 비교에서는 ‘무게’을 더 엄격히 확인합니다.",
                                    TemplateKey.LAPTOP, saved.id()));
            assertThat(saved.resolutionId()).isEqualTo(resolution.id());
        }

        @Test
        void blankFeedbackProposesNoMemory() {
            complete(DecisionStatus.CHOSEN);
            service.addOutcome(decision.id(), outcome(null, null, " ", ""));
            verify(preferences, never()).save(any());
        }

        @Test
        void completesOnlyTheEarliestActiveReminders() {
            complete(DecisionStatus.CHOSEN);
            var earliest = new OutcomeReminder(decision.id(), T0, OutcomeReminder.Channel.EMAIL, T0);
            var sameTime = new OutcomeReminder(decision.id(), T0, OutcomeReminder.Channel.IN_APP, T0);
            sameTime.sent("message", T0);
            var later = new OutcomeReminder(decision.id(), T0.plusSeconds(60), OutcomeReminder.Channel.EMAIL, T0);
            var older = new OutcomeReminder(decision.id(), T0.minusSeconds(60), OutcomeReminder.Channel.EMAIL, T0);
            older.skip();
            when(reminders.findByDecisionIdOrderByDueAtAsc(decision.id())).thenReturn(new ArrayList<>(List.of(older, earliest, sameTime, later)));
            service.addOutcome(decision.id(), outcome(null, null, null, null));
            assertThat(List.of(older.status(), earliest.status(), sameTime.status(), later.status())).containsExactly(
                    OutcomeReminder.Status.SKIPPED, OutcomeReminder.Status.COMPLETED, OutcomeReminder.Status.COMPLETED,
                    OutcomeReminder.Status.PENDING);
        }
    }

    @Nested
    class ConfirmValue {
        private OptionValue generated() {
            var value = decision.addValue(null, option("A").id(), criterion().id(), null, 2, ValueCertainty.ESTIMATED, null, null);
            value.markGenerated(ValueOrigin.WEB_EXTRACTED, VerificationStatus.UNREVIEWED);
            return value;
        }

        @Test
        void confirmsOrDisputesAGeneratedValue() {
            var value = generated();
            var confirmed = service.confirmValue(decision.id(), value.id(), new ConfirmValueRequest(null, 4, null));
            assertThat(confirmed.values()).singleElement().satisfies(item -> {
                assertThat(item.rating()).isEqualTo(4);
                assertThat(item.certainty()).isEqualTo(ValueCertainty.CONFIRMED);
                assertThat(item.origin()).isEqualTo(ValueOrigin.WEB_EXTRACTED);
                assertThat(item.verificationStatus()).isEqualTo(VerificationStatus.CONFIRMED);
            });
            var disputed = service.confirmValue(decision.id(), value.id(), new ConfirmValueRequest(null, null, true));
            assertThat(disputed.values().getFirst().verificationStatus()).isEqualTo(VerificationStatus.DISPUTED);
            assertThat(disputed.values().getFirst().rating()).isEqualTo(4);
        }

        @Test
        void unknownValueIsNotFoundAndCompletedDecisionIsLocked() {
            var value = generated();
            assertThatThrownBy(() -> service.confirmValue(decision.id(), UUID.randomUUID(), new ConfirmValueRequest(null, 4, null)))
                    .isInstanceOf(NotFoundException.class);
            complete(DecisionStatus.ABANDONED);
            assertThatThrownBy(() -> service.confirmValue(decision.id(), value.id(), new ConfirmValueRequest(null, 4, null)))
                    .isInstanceOf(ConflictException.class);
            assertThat(value.verificationStatus()).isEqualTo(VerificationStatus.UNREVIEWED);
            assertThat(value.rating()).isEqualTo(2);
        }
    }

    @Nested
    class ListAndCounts {
        @Test
        void emptyStatusSelectionReturnsAnEmptyPageWithoutQuerying() {
            var page = service.list(Set.of(), 3, 10, DecisionDtos.ListSort.TITLE, DecisionDtos.ListDirection.ASC);
            assertThat(page.items()).isEmpty();
            assertThat(page.page()).isZero();
            assertThat(page.size()).isEqualTo(10);
            assertThat(page.totalElements()).isZero();
            assertThat(page.totalPages()).isZero();
            assertThat(service.selection(Set.of())).isEmpty();
            verifyNoInteractions(decisions);
        }

        @Test
        void countsEveryStatusIncludingZeroInEnumOrder() {
            when(decisions.countStatuses(OWNER)).thenReturn(List.of(new DecisionDtos.StatusCount(DecisionStatus.CHOSEN, 2)));
            assertThat(service.counts()).containsExactly(
                    new DecisionDtos.StatusCount(DecisionStatus.DRAFT, 0), new DecisionDtos.StatusCount(DecisionStatus.CHOSEN, 2),
                    new DecisionDtos.StatusCount(DecisionStatus.DEFERRED, 0), new DecisionDtos.StatusCount(DecisionStatus.ABANDONED, 0),
                    new DecisionDtos.StatusCount(DecisionStatus.ARCHIVED, 0));
        }

        @Test
        void staleOrMissingDeleteChangesNothing() {
            assertThatThrownBy(() -> service.delete(decision.id(), 1)).isInstanceOf(ConflictException.class);
            assertThat(decision.deletedAt()).isNull();
            assertThatThrownBy(() -> service.delete(UUID.randomUUID(), 0)).isInstanceOf(NotFoundException.class);
        }
    }
}
