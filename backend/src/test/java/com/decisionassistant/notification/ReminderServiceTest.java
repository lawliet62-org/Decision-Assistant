package com.decisionassistant.notification;

import com.decisionassistant.common.ConflictException;
import com.decisionassistant.common.InvalidDecisionException;
import com.decisionassistant.common.NotFoundException;
import com.decisionassistant.decision.Decision;
import com.decisionassistant.decision.DecisionRepository;
import com.decisionassistant.decision.DecisionTypes.DecisionStatus;
import com.decisionassistant.decision.DecisionTypes.TemplateKey;
import com.decisionassistant.identity.ApplicationUser;
import com.decisionassistant.identity.ApplicationUserRepository;
import com.decisionassistant.identity.CurrentUser;
import com.decisionassistant.identity.CurrentUserProvider;
import jakarta.validation.Validation;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class ReminderServiceTest {
    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
    private static final UUID OTHER = UUID.fromString("00000000-0000-0000-0000-0000000000bb");
    private static final Instant T0 = Instant.parse("2026-11-01T00:00:00Z");
    private static final Instant LATER = T0.plusSeconds(86_400);

    private final OutcomeReminderRepository reminders = mock(OutcomeReminderRepository.class);
    private final DecisionRepository decisions = mock(DecisionRepository.class);
    private final ApplicationUserRepository users = mock(ApplicationUserRepository.class);
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final ReminderService service = new ReminderService(reminders, decisions, users, currentUser);
    private Decision decision;
    private UUID resolution;
    private OutcomeReminder reminder;

    @BeforeEach void setUp() {
        when(currentUser.current()).thenReturn(new CurrentUser(OWNER, "owner@example.com", "Owner"));
        decision = new Decision(OWNER, "이어폰", TemplateKey.EARBUDS, "earbuds-v1", T0);
        resolution = UUID.randomUUID();
        decision.resolve(DecisionStatus.CHOSEN, T0);
        decision.recordResolution(resolution, true);
        when(decisions.lockByIdAndOwner(decision.id(), OWNER)).thenReturn(Optional.of(decision));
        reminder = new OutcomeReminder(decision.id(), T0, OutcomeReminder.Channel.EMAIL, T0);
        reminder.resolution(resolution);
        when(reminders.findByIdAndDecisionId(reminder.id(), decision.id())).thenReturn(Optional.of(reminder));
    }

    private static ReminderService.UpdateReminderRequest request(String action, Instant dueAt) {
        return new ReminderService.UpdateReminderRequest(action, dueAt);
    }

    @Test void preferenceReadsAndChangesOnlyTheCurrentUser() {
        var owner = new ApplicationUser(OWNER, "owner@example.com", "owner@example.com", "Owner", T0);
        var other = new ApplicationUser(OTHER, "other@example.com", "other@example.com", "Other", T0);
        when(users.findById(OWNER)).thenReturn(Optional.of(owner));
        when(users.findById(OTHER)).thenReturn(Optional.of(other));
        assertThat(service.preference().emailEnabled()).isTrue();
        assertThat(service.updatePreference(new ReminderService.UpdateNotificationPreferenceRequest(false)).emailEnabled()).isFalse();
        assertThat(owner.reminderEmailsEnabled()).isFalse();
        assertThat(other.reminderEmailsEnabled()).isTrue();
        assertThat(service.preference().emailEnabled()).isFalse();
        assertThat(service.updatePreference(new ReminderService.UpdateNotificationPreferenceRequest(true)).emailEnabled()).isTrue();
        assertThat(owner.reminderEmailsEnabled()).isTrue();
        verify(users, never()).findById(OTHER);
    }

    @Test void decisionOfAnotherOwnerOrInTrashIsNotFoundBeforeReadingTheReminder() {
        when(currentUser.current()).thenReturn(new CurrentUser(OTHER, "other@example.com", "Other"));
        assertThatThrownBy(() -> service.updateReminder(decision.id(), reminder.id(), request("SKIP", null)))
                .isInstanceOf(NotFoundException.class);
        verify(reminders, never()).findByIdAndDecisionId(any(), any());
        assertThat(reminder.status()).isEqualTo(OutcomeReminder.Status.PENDING);
    }

    @Test void reminderOfAnotherDecisionIsNotFound() {
        var foreign = UUID.randomUUID();
        when(reminders.findByIdAndDecisionId(foreign, decision.id())).thenReturn(Optional.empty());
        assertThatThrownBy(() -> service.updateReminder(decision.id(), foreign, request("SKIP", null)))
                .isInstanceOf(NotFoundException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"SKIP", "skip", "Skip"})
    void skipStopsThePendingReminder(String action) {
        service.updateReminder(decision.id(), reminder.id(), request(action, null));
        assertThat(reminder.status()).isEqualTo(OutcomeReminder.Status.SKIPPED);
    }

    @ParameterizedTest
    @ValueSource(strings = {"RESCHEDULE", "reschedule"})
    void rescheduleMovesTheCurrentResolutionReminder(String action) {
        reminder.failed("temporary", T0);
        service.updateReminder(decision.id(), reminder.id(), request(action, LATER));
        assertThat(reminder.status()).isEqualTo(OutcomeReminder.Status.PENDING);
        assertThat(reminder.dueAt()).isEqualTo(LATER);
        assertThat(reminder.lastError()).isNull();
    }

    @ParameterizedTest
    @EnumSource(value = DecisionStatus.class, names = "CHOSEN", mode = EnumSource.Mode.EXCLUDE)
    void rescheduleIsRejectedWhenTheDecisionIsNotChosen(DecisionStatus status) {
        decision.resolve(status, T0);
        assertThatThrownBy(() -> service.updateReminder(decision.id(), reminder.id(), request("RESCHEDULE", LATER)))
                .isInstanceOf(ConflictException.class);
        assertThat(reminder.dueAt()).isEqualTo(T0);
    }

    @Test void rescheduleIsRejectedForAReminderOfAReplacedResolution() {
        reminder.resolution(UUID.randomUUID());
        reminder.skip();
        assertThatThrownBy(() -> service.updateReminder(decision.id(), reminder.id(), request("RESCHEDULE", LATER)))
                .isInstanceOf(ConflictException.class);
        assertThat(reminder.status()).isEqualTo(OutcomeReminder.Status.SKIPPED);
        assertThat(reminder.dueAt()).isEqualTo(T0);
    }

    @ParameterizedTest
    @CsvSource(value = {"RESCHEDULE,NULL", "DELETE,2026-12-01T00:00:00Z", "SEND,NULL"}, nullValues = "NULL")
    void unknownActionOrRescheduleWithoutDueAtIsInvalid(String action, String dueAt) {
        assertThatThrownBy(() -> service.updateReminder(decision.id(), reminder.id(),
                request(action, dueAt == null ? null : Instant.parse(dueAt)))).isInstanceOf(InvalidDecisionException.class);
        assertThat(reminder.status()).isEqualTo(OutcomeReminder.Status.PENDING);
        assertThat(reminder.dueAt()).isEqualTo(T0);
    }

    @ParameterizedTest
    @ValueSource(strings = {"", " "})
    void blankActionIsRejectedByRequestValidation(String action) {
        try (var factory = Validation.buildDefaultValidatorFactory()) {
            assertThat(factory.getValidator().validate(request(action, null)))
                    .extracting(violation -> violation.getPropertyPath().toString()).containsExactly("action");
            assertThat(factory.getValidator().validate(request(null, null))).hasSize(1);
            assertThat(factory.getValidator().validate(request("SKIP", null))).isEmpty();
        }
    }
}
