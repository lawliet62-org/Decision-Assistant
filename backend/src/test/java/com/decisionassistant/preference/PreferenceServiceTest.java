package com.decisionassistant.preference;

import com.decisionassistant.common.InvalidDecisionException;
import com.decisionassistant.common.NotFoundException;
import com.decisionassistant.decision.Decision;
import com.decisionassistant.decision.DecisionRepository;
import com.decisionassistant.decision.DecisionTypes.TemplateKey;
import com.decisionassistant.identity.CurrentUser;
import com.decisionassistant.identity.CurrentUserProvider;
import jakarta.validation.Validation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 성향 기억의 사용자 확인·수정·제외·삭제와 소유자·원본 수명 확인을 DB 없이 검증한다. */
class PreferenceServiceTest {
    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
    private static final UUID OTHER = UUID.fromString("00000000-0000-0000-0000-0000000000bb");
    private static final Instant T0 = Instant.parse("2026-11-01T00:00:00Z");

    private final PreferenceMemoryRepository memories = mock(PreferenceMemoryRepository.class);
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final DecisionRepository decisions = mock(DecisionRepository.class);
    private final PreferenceService service = new PreferenceService(memories, currentUser, decisions);
    private UUID source;
    private PreferenceMemory memory;

    @BeforeEach void setUp() {
        when(currentUser.current()).thenReturn(new CurrentUser(OWNER, "owner@example.com", "Owner"));
        source = UUID.randomUUID();
        memory = memory(source);
        when(memories.findByIdAndOwnerUserId(memory.id(), OWNER)).thenReturn(Optional.of(memory));
        when(decisions.lockByIdAndOwner(source, OWNER)).thenReturn(Optional.of(mock(Decision.class)));
    }

    private static PreferenceMemory memory(UUID sourceDecision) {
        return new PreferenceMemory(OWNER, TemplateKey.EARBUDS, "배터리", "배터리를 중요하게 봅니다.", 3,
                sourceDecision, UUID.randomUUID(), T0);
    }

    private static PreferenceDtos.UpdatePreferenceRequest request(String action, String statement, Integer strength) {
        return new PreferenceDtos.UpdatePreferenceRequest(action, statement, strength);
    }

    @Test void newMemoryIsAProposedLowConfidenceProjectionOfItsSource() {
        var outcome = UUID.randomUUID();
        var created = new PreferenceMemory(OWNER, TemplateKey.EARBUDS, "착용감", "문장", 2, source, outcome, T0);
        assertThat(created.status()).isEqualTo(PreferenceMemory.Status.PROPOSED);
        assertThat(created.confidence()).isEqualTo(PreferenceMemory.Confidence.LOW);
        assertThat(created.ownerUserId()).isEqualTo(OWNER);
        assertThat(created.sourceDecisionId()).isEqualTo(source);
        assertThat(created.sourceOutcomeId()).isEqualTo(outcome);
    }

    @Test void listsOnlyTheCurrentUsersMemoriesWithAllResponseFields() {
        when(memories.findAllByOwnerUserIdOrderByUpdatedAtDesc(OWNER)).thenReturn(List.of(memory));
        assertThat(service.list()).containsExactly(new PreferenceDtos.PreferenceResponse(memory.id(), TemplateKey.EARBUDS,
                "배터리", "배터리를 중요하게 봅니다.", 3, "PROPOSED", "LOW", source));
        verify(memories).findAllByOwnerUserIdOrderByUpdatedAtDesc(OWNER);
        verify(memories, never()).findAllByOwnerUserIdOrderByUpdatedAtDesc(OTHER);
    }

    @ParameterizedTest
    @CsvSource({"CONFIRM,CONFIRMED", "confirm,CONFIRMED", "DISMISS,DISMISSED", "Dismiss,DISMISSED"})
    void confirmAndDismissChangeOnlyTheStatus(String action, String expected) {
        var response = service.update(memory.id(), request(action, "무시되는 문장", 1));
        assertThat(response.status()).isEqualTo(expected);
        assertThat(memory.status()).isEqualTo(PreferenceMemory.Status.valueOf(expected));
        assertThat(memory.statement()).isEqualTo("배터리를 중요하게 봅니다.");
        assertThat(memory.strength()).isEqualTo(3);
    }

    @Test void editTrimsTheStatementChangesStrengthAndConfirms() {
        var response = service.update(memory.id(), request("edit", "  가벼운 무게가 더 중요합니다.  ", 1));
        assertThat(memory.statement()).isEqualTo("가벼운 무게가 더 중요합니다.");
        assertThat(memory.strength()).isEqualTo(1);
        assertThat(memory.status()).isEqualTo(PreferenceMemory.Status.CONFIRMED);
        assertThat(response.statement()).isEqualTo("가벼운 무게가 더 중요합니다.");
        assertThat(response.strength()).isEqualTo(1);
        assertThat(response.status()).isEqualTo("CONFIRMED");
    }

    @ParameterizedTest
    @CsvSource(value = {"EDIT,NULL,2", "EDIT,'',2", "EDIT,'   ',2", "EDIT,문장,NULL", "FORGET,문장,2", "DELETE,NULL,NULL"},
            nullValues = "NULL")
    void invalidEditOrUnknownActionLeavesTheMemoryUnchanged(String action, String statement, Integer strength) {
        assertThatThrownBy(() -> service.update(memory.id(), request(action, statement, strength)))
                .isInstanceOf(InvalidDecisionException.class);
        assertThat(memory.status()).isEqualTo(PreferenceMemory.Status.PROPOSED);
        assertThat(memory.statement()).isEqualTo("배터리를 중요하게 봅니다.");
        assertThat(memory.strength()).isEqualTo(3);
    }

    @Test void memoryOfAnotherOwnerIsNotFoundAndNeverChangedOrDeleted() {
        when(currentUser.current()).thenReturn(new CurrentUser(OTHER, "other@example.com", "Other"));
        when(memories.findByIdAndOwnerUserId(memory.id(), OTHER)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.update(memory.id(), request("CONFIRM", null, null))).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.delete(memory.id())).isInstanceOf(NotFoundException.class);
        assertThat(memory.status()).isEqualTo(PreferenceMemory.Status.PROPOSED);
        verify(memories, never()).delete(any());
        verifyNoInteractions(decisions);
    }

    @Test void memoryWhoseSourceDecisionIsTrashedOrNotOwnedIsNotFound() {
        // lockByIdAndOwner는 휴지통(deleted_at)에 있거나 다른 사용자의 결정을 돌려주지 않는다.
        when(decisions.lockByIdAndOwner(source, OWNER)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.update(memory.id(), request("CONFIRM", null, null))).isInstanceOf(NotFoundException.class);
        assertThatThrownBy(() -> service.delete(memory.id())).isInstanceOf(NotFoundException.class);
        assertThat(memory.status()).isEqualTo(PreferenceMemory.Status.PROPOSED);
        verify(memories, never()).delete(any());
    }

    @Test void memorySupersededWhileWaitingForTheSourceLockIsNotFound() {
        when(memories.findByIdAndOwnerUserId(memory.id(), OWNER)).thenReturn(Optional.of(memory), Optional.empty());
        assertThatThrownBy(() -> service.update(memory.id(), request("CONFIRM", null, null))).isInstanceOf(NotFoundException.class);
        assertThat(memory.status()).isEqualTo(PreferenceMemory.Status.PROPOSED);
    }

    @Test void updateAppliesToTheMemoryReadAfterTheSourceLock() {
        var reread = memory(source);
        when(memories.findByIdAndOwnerUserId(memory.id(), OWNER)).thenReturn(Optional.of(memory), Optional.of(reread));
        service.update(memory.id(), request("DISMISS", null, null));
        assertThat(reread.status()).isEqualTo(PreferenceMemory.Status.DISMISSED);
        assertThat(memory.status()).isEqualTo(PreferenceMemory.Status.PROPOSED);
    }

    @Test void memoryWithoutSourceDecisionDoesNotLockAnyDecision() {
        var orphan = memory(null);
        when(memories.findByIdAndOwnerUserId(orphan.id(), OWNER)).thenReturn(Optional.of(orphan));
        service.update(orphan.id(), request("CONFIRM", null, null));
        assertThat(orphan.status()).isEqualTo(PreferenceMemory.Status.CONFIRMED);
        verifyNoInteractions(decisions);
    }

    @Test void deleteRemovesTheOwnedMemoryAfterCheckingItsSource() {
        service.delete(memory.id());
        verify(decisions).lockByIdAndOwner(source, OWNER);
        verify(memories).delete(memory);
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 3})
    void strengthWithinOneToThreeIsValid(int strength) {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            assertThat(factory.getValidator().validate(request("EDIT", "문장", strength))).isEmpty();
            assertThat(factory.getValidator().validate(request("CONFIRM", null, null))).isEmpty();
        }
    }

    @ParameterizedTest
    @CsvSource(value = {"EDIT,0,strength", "EDIT,4,strength", "'',2,action", "' ',2,action", "NULL,2,action"}, nullValues = "NULL")
    void invalidRequestFieldsAreRejected(String action, Integer strength, String field) {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            assertThat(factory.getValidator().validate(request(action, "문장", strength)))
                    .extracting(violation -> violation.getPropertyPath().toString()).containsExactly(field);
        }
    }
}
