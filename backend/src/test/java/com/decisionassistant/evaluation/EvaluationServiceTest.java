package com.decisionassistant.evaluation;

import com.decisionassistant.ai.AiCallExecutor;
import com.decisionassistant.ai.AiContracts;
import com.decisionassistant.ai.AiDataPolicy;
import com.decisionassistant.ai.AiProperties;
import com.decisionassistant.common.ConflictException;
import com.decisionassistant.common.InvalidDecisionException;
import com.decisionassistant.common.NotFoundException;
import com.decisionassistant.decision.Decision;
import com.decisionassistant.decision.DecisionService;
import com.decisionassistant.decision.DecisionTaskWriter;
import com.decisionassistant.decision.DecisionTypes;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.ObjectProvider;
import tools.jackson.databind.json.JsonMapper;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.function.Function;

import static com.decisionassistant.decision.DecisionTypes.ConstraintStatus.PASS;
import static com.decisionassistant.decision.DecisionTypes.CriterionKind.RATING_1_TO_5;
import static com.decisionassistant.decision.DecisionTypes.PreferenceDirection.NOT_APPLICABLE;
import static com.decisionassistant.decision.DecisionTypes.ValueCertainty.CONFIRMED;
import static com.decisionassistant.evaluation.EvaluationDtos.CreateEvaluationRequest;
import static com.decisionassistant.evaluation.EvaluationDtos.RetryLlmRequest;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

class EvaluationServiceTest {

    private final UUID decisionId = UUID.randomUUID();
    private final UUID optionA = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private final UUID optionB = UUID.fromString("00000000-0000-0000-0000-00000000000b");
    private final UUID criterion = UUID.fromString("00000000-0000-0000-0000-0000000000c1");

    private final SnapshotLoader snapshots = mock(SnapshotLoader.class);
    private final DecisionService decisions = mock(DecisionService.class);
    private final EvaluationRepository evaluations = mock(EvaluationRepository.class);
    private final DecisionTaskWriter writer = mock(DecisionTaskWriter.class);
    private final AiCallExecutor aiExecutor = mock(AiCallExecutor.class);
    private final AiContracts.DecisionAssessor assessor = mock(AiContracts.DecisionAssessor.class);
    private final List<Evaluation> saved = new ArrayList<>();
    private Decision parent;

    @Test
    void createsAnAlgorithmEvaluationWithoutCallingAiWhenLlmIsNotRequested() {
        var snapshot = snapshot(5, 3);
        prepare(snapshot, 0);

        var response = service(aiEnabled()).create(decisionId, new CreateEvaluationRequest(0, false, false, null));

        assertThat(response.decisionId()).isEqualTo(decisionId);
        assertThat(response.decisionVersion()).isZero();
        assertThat(response.llmStatus()).isEqualTo(Evaluation.LlmStatus.NOT_REQUESTED);
        assertThat(response.algorithmResult().recommendedOptionId()).isEqualTo(optionA);
        assertThat(response.inputHash()).matches("[0-9a-f]{64}");
        assertThat(response.llmAssessment()).isNull();
        assertThat(saved).hasSize(1);
        assertThat(saved.getFirst().inputSnapshot()).isSameAs(snapshot);
        verifyNoInteractions(assessor, aiExecutor, decisions);
    }

    @Test
    void hashesTheSnapshotDeterministicallyAndDistinguishesDifferentInputs() {
        prepare(snapshot(5, 3), 0);
        var service = service(aiEnabled());
        var first = service.create(decisionId, new CreateEvaluationRequest(0, false, false, null)).inputHash();
        prepare(snapshot(5, 3), 0);
        var same = service.create(decisionId, new CreateEvaluationRequest(0, false, false, null)).inputHash();
        prepare(snapshot(5, 4), 0);
        var different = service.create(decisionId, new CreateEvaluationRequest(0, false, false, null)).inputHash();

        assertThat(same).isEqualTo(first);
        assertThat(different).isNotEqualTo(first);
    }

    @Test
    void rejectsTheEvaluationWhenTheDraftChangedBeforeTheParentLockWasTaken() {
        prepare(snapshot(5, 3), 1);

        assertThatThrownBy(() -> service(aiEnabled())
                .create(decisionId, new CreateEvaluationRequest(0, false, false, null)))
                .isInstanceOf(ConflictException.class);
        verify(evaluations, never()).saveAndFlush(any());
    }

    @Test
    void requiresTheStoredAiConsentOfAGuidedDecisionBeforeLoadingTheSnapshot() {
        var decision = mock(Decision.class);
        when(decision.intentText()).thenReturn("카메라가 좋은 휴대폰");
        when(decision.aiConsent()).thenReturn(false);
        when(decisions.required(decisionId)).thenReturn(decision);

        assertThatThrownBy(() -> service(aiEnabled())
                .create(decisionId, new CreateEvaluationRequest(0, true, true, null)))
                .isInstanceOf(ConflictException.class)
                .hasMessage("이 Decision에는 AI 처리 동의가 없습니다.");
        verifyNoInteractions(snapshots, assessor, aiExecutor, writer);
    }

    @Test
    void requiresTheSensitiveDataAcknowledgementForGeminiBeforeAnyWork() {
        var gemini = new AiProperties(true, "gemini", "gemini-model", Duration.ofSeconds(5));

        assertThatThrownBy(() -> service(gemini)
                .create(decisionId, new CreateEvaluationRequest(0, true, true, false)))
                .isInstanceOf(InvalidDecisionException.class);
        assertThatThrownBy(() -> service(gemini)
                .retry(decisionId, UUID.randomUUID(), new RetryLlmRequest(true, null)))
                .isInstanceOf(InvalidDecisionException.class);
        verifyNoInteractions(snapshots, decisions, evaluations, assessor, aiExecutor, writer);
    }

    @Test
    void keepsTheAlgorithmResultAndRecordsAFailureWhenAiIsDisabled() {
        prepare(snapshot(5, 3), 0);
        manualDecision();
        var disabled = new AiProperties(false, "openai", "model-x", Duration.ofSeconds(5));

        var response = service(disabled).create(decisionId, new CreateEvaluationRequest(0, true, true, null));

        assertThat(response.llmStatus()).isEqualTo(Evaluation.LlmStatus.FAILED);
        assertThat(response.llmError()).isEqualTo("AI가 비활성화되어 있습니다.");
        assertThat(response.provider()).isEqualTo("openai");
        assertThat(response.model()).isEqualTo("model-x");
        assertThat(response.llmLatencyMs()).isZero();
        assertThat(response.algorithmResult().recommendedOptionId()).isEqualTo(optionA);
        verifyNoInteractions(assessor, aiExecutor);
    }

    @Test
    void sendsOnlyTheSnapshotToTheAssessorAndRecordsMetadataOnSuccess() {
        var snapshot = snapshot(5, 3);
        prepare(snapshot, 0);
        manualDecision();
        assessorReturns(new AiContracts.AiResult<>(assessment(optionB.toString(), false), 120, 45));

        var response = service(aiEnabled()).create(decisionId, new CreateEvaluationRequest(0, true, true, null));

        verify(assessor).assess(snapshot);
        assertThat(response.llmStatus()).isEqualTo(Evaluation.LlmStatus.SUCCEEDED);
        assertThat(response.llmAssessment().recommendedOptionId()).isEqualTo(optionB.toString());
        assertThat(response.llmError()).isNull();
        assertThat(response.provider()).isEqualTo("openai");
        assertThat(response.model()).isEqualTo("model-x");
        assertThat(response.promptVersion()).isEqualTo("assessment-v1");
        assertThat(response.schemaVersion()).isEqualTo("llm-assessment-v1");
        assertThat(response.inputTokens()).isEqualTo(120);
        assertThat(response.outputTokens()).isEqualTo(45);
        // LLM 추천이 달라도 algorithm 추천은 그대로다(ADR 0002).
        assertThat(response.algorithmResult().recommendedOptionId()).isEqualTo(optionA);
    }

    @Test
    void acceptsAnAbstentionWithoutARecommendation() {
        prepare(snapshot(5, 3), 0);
        manualDecision();
        assessorReturns(new AiContracts.AiResult<>(assessment(null, true), 1, 1));

        var response = service(aiEnabled()).create(decisionId, new CreateEvaluationRequest(0, true, true, null));

        assertThat(response.llmStatus()).isEqualTo(Evaluation.LlmStatus.SUCCEEDED);
    }

    @ParameterizedTest(name = "recommended={0} abstained={1}")
    @CsvSource(value = {
            "not-a-uuid, false, LLM recommendation must be a valid Option id",
            "null, false, LLM recommendation must be a valid Option id",
            "00000000-0000-0000-0000-0000000000ff, false, LLM recommended an Option outside the snapshot",
            "00000000-0000-0000-0000-00000000000a, true, abstained assessment cannot recommend an option"
    }, nullValues = "null")
    void rejectsAssessmentsThatBreakTheSnapshotContract(String recommended, boolean abstained, String error) {
        prepare(snapshot(5, 3), 0);
        manualDecision();
        assessorReturns(new AiContracts.AiResult<>(assessment(recommended, abstained), 1, 1));

        var response = service(aiEnabled()).create(decisionId, new CreateEvaluationRequest(0, true, true, null));

        assertThat(response.llmStatus()).isEqualTo(Evaluation.LlmStatus.FAILED);
        assertThat(response.llmError()).isEqualTo(error);
        assertThat(response.llmAssessment()).isNull();
        assertThat(response.algorithmResult().recommendedOptionId()).isEqualTo(optionA);
    }

    @Test
    void recordsProviderFailuresWithoutInvalidatingTheAlgorithmResult() {
        prepare(snapshot(5, 3), 0);
        manualDecision();
        when(assessor.assess(any())).thenThrow(new IllegalStateException("provider down"));
        executorRunsCallables();

        var response = service(aiEnabled()).create(decisionId, new CreateEvaluationRequest(0, true, true, null));

        assertThat(response.llmStatus()).isEqualTo(Evaluation.LlmStatus.FAILED);
        assertThat(response.llmError()).isEqualTo("provider down");
        assertThat(response.algorithmResult().options()).hasSize(2);
    }

    @Test
    void doesNotRetryASucceededAssessment() {
        var evaluation = storedEvaluation();
        evaluation.llmSucceeded(assessment(optionA.toString(), false), "openai", "model-x", "assessment-v1",
                "llm-assessment-v1", 10, 1, 1);
        when(evaluations.findByIdAndDecisionId(evaluation.id(), decisionId)).thenReturn(Optional.of(evaluation));

        assertThatThrownBy(() -> service(aiEnabled())
                .retry(decisionId, evaluation.id(), new RetryLlmRequest(true, null)))
                .isInstanceOf(ConflictException.class);
        verifyNoInteractions(writer, assessor, aiExecutor);
    }

    @Test
    void retriesAFailedAssessmentWithTheStoredSnapshot() {
        var evaluation = storedEvaluation();
        evaluation.llmFailed("timeout", "openai", "model-x", "assessment-v1", "llm-assessment-v1", 10);
        when(evaluations.findByIdAndDecisionId(evaluation.id(), decisionId)).thenReturn(Optional.of(evaluation));
        prepareWriter(0);
        assessorReturns(new AiContracts.AiResult<>(assessment(optionA.toString(), false), 3, 4));

        var response = service(aiEnabled()).retry(decisionId, evaluation.id(), new RetryLlmRequest(true, null));

        verify(assessor).assess(evaluation.inputSnapshot());
        verifyNoInteractions(snapshots);
        assertThat(response.llmStatus()).isEqualTo(Evaluation.LlmStatus.SUCCEEDED);
        assertThat(response.llmError()).isNull();
        assertThat(response.inputHash()).isEqualTo("stored-hash");
    }

    @Test
    void hidesEvaluationsThatBelongToAnotherDecision() {
        var evaluationId = UUID.randomUUID();
        when(evaluations.findByIdAndDecisionId(evaluationId, decisionId)).thenReturn(Optional.empty());

        assertThatThrownBy(() -> service(aiEnabled()).get(decisionId, evaluationId))
                .isInstanceOf(NotFoundException.class);
        verify(decisions).required(decisionId);
    }

    @Test
    void checksDecisionOwnershipBeforeLookingUpTheEvaluation() {
        var evaluationId = UUID.randomUUID();
        when(decisions.required(decisionId)).thenThrow(new NotFoundException("Decision을 찾을 수 없습니다"));

        assertThatThrownBy(() -> service(aiEnabled()).get(decisionId, evaluationId))
                .isInstanceOf(NotFoundException.class);
        verifyNoInteractions(evaluations);
    }

    private EvaluationService service(AiProperties properties) {
        @SuppressWarnings("unchecked")
        ObjectProvider<AiContracts.DecisionAssessor> provider = mock(ObjectProvider.class);
        when(provider.getIfAvailable()).thenReturn(assessor);
        return new EvaluationService(snapshots, decisions, new AlgorithmEvaluator(), evaluations,
                JsonMapper.builder().build(), provider, aiExecutor, properties, new AiDataPolicy(properties), writer);
    }

    private AiProperties aiEnabled() {
        return new AiProperties(true, "openai", "model-x", Duration.ofSeconds(5));
    }

    private void prepare(DecisionSnapshot snapshot, long parentVersion) {
        doReturn(snapshot).when(snapshots).load(eq(decisionId), anyLong());
        prepareWriter(parentVersion);
    }

    private void prepareWriter(long parentVersion) {
        // 여러 번 호출돼도 기존 stub을 실행하지 않도록 doAnswer 형식을 쓴다.
        parent = mock(Decision.class);
        when(parent.version()).thenReturn(parentVersion);
        doAnswer(invocation -> {
            Function<Decision, Object> action = invocation.getArgument(1);
            return action.apply(parent);
        }).when(writer).write(eq(decisionId), any());
        doAnswer(invocation -> {
            Evaluation evaluation = invocation.getArgument(0);
            saved.add(evaluation);
            return evaluation;
        }).when(evaluations).saveAndFlush(any());
        doAnswer(invocation -> saved.stream()
                .filter(item -> item.id().equals(invocation.getArgument(0))).reduce((first, last) -> last))
                .when(evaluations).findById(any());
    }

    private void manualDecision() {
        var decision = mock(Decision.class);
        when(decision.intentText()).thenReturn(null);
        when(decisions.required(decisionId)).thenReturn(decision);
    }

    private void assessorReturns(AiContracts.AiResult<AiContracts.LlmAssessment> result) {
        when(assessor.assess(any())).thenReturn(result);
        executorRunsCallables();
    }

    private void executorRunsCallables() {
        when(aiExecutor.call(any())).thenAnswer(invocation -> ((Callable<?>) invocation.getArgument(0)).call());
    }

    private Evaluation storedEvaluation() {
        var snapshot = snapshot(5, 3);
        return new Evaluation(decisionId, 0, snapshot, "stored-hash",
                new AlgorithmEvaluator().evaluate(snapshot), true, Instant.EPOCH);
    }

    private AiContracts.LlmAssessment assessment(String recommended, boolean abstained) {
        return new AiContracts.LlmAssessment(recommended, abstained, "summary", List.of(), List.of(), List.of(), List.of());
    }

    private DecisionSnapshot snapshot(int ratingA, int ratingB) {
        return new DecisionSnapshot(decisionId, 0, "Laptop", "개발", null,
                List.of(
                        new DecisionSnapshot.OptionSnapshot(optionA, "A", null, List.of(
                                new DecisionSnapshot.ValueSnapshot(criterion, null, ratingA, CONFIRMED, null, null))),
                        new DecisionSnapshot.OptionSnapshot(optionB, "B", null, List.of(
                                new DecisionSnapshot.ValueSnapshot(criterion, null, ratingB, CONFIRMED, null, null)))),
                List.of(new DecisionSnapshot.CriterionSnapshot(criterion, "Fit", RATING_1_TO_5, NOT_APPLICABLE,
                        BigDecimal.ONE, null, null, null)),
                List.of(new DecisionSnapshot.ConstraintSnapshot(UUID.fromString("00000000-0000-0000-0000-0000000000d1"),
                        "Ports", DecisionTypes.ConstraintKind.MANUAL, Map.of(optionA, PASS, optionB, PASS))));
    }
}
