package com.decisionassistant.notification;

import com.decisionassistant.decision.Decision;
import com.decisionassistant.decision.DecisionRepository;
import com.decisionassistant.decision.DecisionTypes.DecisionStatus;
import com.decisionassistant.decision.DecisionTypes.TemplateKey;
import com.decisionassistant.identity.ApplicationUser;
import com.decisionassistant.identity.ApplicationUserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/** 발송 대상 재확인·동의·재시도 분기를 DB 없이 검증한다. SQL 조건과 잠금 경합은 DecisionApiIntegrationTest가 다룬다. */
class OutcomeReminderWorkerTest {
    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-0000000000aa");
    private static final Instant T0 = Instant.parse("2026-11-01T00:00:00Z");
    private static final String BASE_URL = "https://app.example.com";

    private final OutcomeReminderRepository reminders = mock(OutcomeReminderRepository.class);
    private final DecisionRepository decisions = mock(DecisionRepository.class);
    private final ApplicationUserRepository users = mock(ApplicationUserRepository.class);
    private final ReminderDeliveryPort delivery = mock(ReminderDeliveryPort.class);
    private ApplicationUser user;
    private Decision decision;
    private UUID resolution;

    @BeforeEach void setUp() {
        user = new ApplicationUser(OWNER, "owner@example.com", "owner@example.com", "Owner", T0);
        when(users.findById(OWNER)).thenReturn(Optional.of(user));
        decision = new Decision(OWNER, "무선 이어폰 비교", TemplateKey.EARBUDS, "earbuds-v1", T0);
        resolution = UUID.randomUUID();
        decision.resolve(DecisionStatus.CHOSEN, T0);
        decision.recordResolution(resolution, true);
        when(decisions.lockById(decision.id())).thenReturn(Optional.of(decision));
    }

    private OutcomeReminderWorker worker(boolean enabled) {
        return new OutcomeReminderWorker(reminders, decisions, users, delivery,
                new ReminderProperties(enabled, "https://resend.example.com", "fixture-key", "from@example.com"), BASE_URL);
    }

    private OutcomeReminder due(OutcomeReminder.Channel channel) {
        var reminder = new OutcomeReminder(decision.id(), T0, channel, T0);
        reminder.resolution(resolution);
        return reminder;
    }

    /** 조회와 잠금 후 재확인이 모두 이 reminder를 돌려주도록 한다. */
    private void selected(OutcomeReminder... items) {
        when(reminders.findTop10ByStatusAndDueAtLessThanEqualOrderByDueAtAsc(eq(OutcomeReminder.Status.PENDING), any()))
                .thenReturn(List.of(items));
        for (var item : items) when(reminders.pendingForDelivery(eq(item.id()), any())).thenReturn(Optional.of(item));
    }

    @Test void disabledDeliveryDoesNotQueryOrSend() {
        worker(false).sendDue();
        verifyNoInteractions(reminders, decisions, users, delivery);
    }

    @Test void sendsCurrentEmailReminderWithOwnerAddressTitleAndOutcomeLink() {
        var reminder = due(OutcomeReminder.Channel.EMAIL);
        selected(reminder);
        when(delivery.send(reminder.id(), "owner@example.com", "무선 이어폰 비교",
                BASE_URL + "/decisions/" + decision.id() + "#outcome")).thenReturn("message-1");
        var before = Instant.now();
        worker(true).sendDue();
        var after = Instant.now();

        var now = ArgumentCaptor.forClass(Instant.class);
        verify(reminders).findTop10ByStatusAndDueAtLessThanEqualOrderByDueAtAsc(eq(OutcomeReminder.Status.PENDING), now.capture());
        assertThat(now.getValue()).isBetween(before, after);
        verify(reminders).pendingForDelivery(reminder.id(), now.getValue());
        assertThat(reminder.status()).isEqualTo(OutcomeReminder.Status.SENT);
        assertThat(reminder.providerMessageId()).isEqualTo("message-1");
        assertThat(reminder.sentAt()).isEqualTo(now.getValue());
    }

    @Test void inAppRemindersAreNotLockedOrEmailed() {
        selected(due(OutcomeReminder.Channel.IN_APP));
        worker(true).sendDue();
        verifyNoInteractions(decisions, delivery);
    }

    @Test void trashedOrDeletedDecisionIsNotEmailed() {
        var reminder = due(OutcomeReminder.Channel.EMAIL);
        selected(reminder);
        // lockById는 휴지통(deleted_at)·영구 삭제된 결정을 돌려주지 않는다.
        when(decisions.lockById(decision.id())).thenReturn(Optional.empty());
        worker(true).sendDue();
        verifyNoInteractions(delivery);
        assertThat(reminder.status()).isEqualTo(OutcomeReminder.Status.PENDING);
        assertThat(reminder.attemptCount()).isZero();
    }

    @ParameterizedTest
    @EnumSource(value = DecisionStatus.class, names = "CHOSEN", mode = EnumSource.Mode.EXCLUDE)
    void decisionThatIsNoLongerChosenIsNotEmailed(DecisionStatus status) {
        var reminder = due(OutcomeReminder.Channel.EMAIL);
        selected(reminder);
        decision.resolve(status, T0);
        worker(true).sendDue();
        verifyNoInteractions(delivery);
        assertThat(reminder.status()).isEqualTo(OutcomeReminder.Status.PENDING);
    }

    @Test void reminderAlreadyHandledByAnotherWorkerIsNotSentTwice() {
        var reminder = due(OutcomeReminder.Channel.EMAIL);
        selected(reminder);
        // 잠금을 얻은 뒤 다시 읽었을 때 PENDING·기한 조건을 만족하지 않는다(이미 SENT·SKIPPED 등).
        when(reminders.pendingForDelivery(eq(reminder.id()), any())).thenReturn(Optional.empty());
        worker(true).sendDue();
        verifyNoInteractions(delivery);
        verify(users, never()).findById(any());
    }

    @Test void reminderOfAReplacedResolutionIsNotEmailed() {
        var reminder = due(OutcomeReminder.Channel.EMAIL);
        reminder.resolution(UUID.randomUUID());
        selected(reminder);
        worker(true).sendDue();
        verifyNoInteractions(delivery);
        assertThat(reminder.status()).isEqualTo(OutcomeReminder.Status.PENDING);
    }

    @Test void ownerWhoTurnedOffEmailsIsSkippedWithoutSending() {
        var reminder = due(OutcomeReminder.Channel.EMAIL);
        selected(reminder);
        user.reminderEmailsEnabled(false);
        worker(true).sendDue();
        verifyNoInteractions(delivery);
        assertThat(reminder.status()).isEqualTo(OutcomeReminder.Status.SKIPPED);
        assertThat(reminder.attemptCount()).isZero();
    }

    @Test void deliveryFailureIsRecordedForRetryAndDoesNotStopOtherReminders() {
        var failing = due(OutcomeReminder.Channel.EMAIL);
        var withoutMessage = due(OutcomeReminder.Channel.EMAIL);
        var succeeding = due(OutcomeReminder.Channel.EMAIL);
        selected(failing, withoutMessage, succeeding);
        when(delivery.send(eq(failing.id()), anyString(), anyString(), anyString())).thenThrow(new IllegalStateException("provider down"));
        when(delivery.send(eq(withoutMessage.id()), anyString(), anyString(), anyString())).thenThrow(new RuntimeException());
        when(delivery.send(eq(succeeding.id()), anyString(), anyString(), anyString())).thenReturn("message-3");
        worker(true).sendDue();

        var now = ArgumentCaptor.forClass(Instant.class);
        verify(reminders).findTop10ByStatusAndDueAtLessThanEqualOrderByDueAtAsc(any(), now.capture());
        assertThat(failing.status()).isEqualTo(OutcomeReminder.Status.PENDING);
        assertThat(failing.attemptCount()).isEqualTo(1);
        assertThat(failing.dueAt()).isEqualTo(now.getValue().plusSeconds(600));
        assertThat(failing.lastError()).isEqualTo("provider down");
        assertThat(withoutMessage.lastError()).isEqualTo("이메일 전송 실패");
        assertThat(withoutMessage.attemptCount()).isEqualTo(1);
        assertThat(succeeding.status()).isEqualTo(OutcomeReminder.Status.SENT);
        assertThat(succeeding.providerMessageId()).isEqualTo("message-3");
    }

    @Test void thirdDeliveryFailureStopsRetrying() {
        var reminder = due(OutcomeReminder.Channel.EMAIL);
        reminder.failed("first", T0);
        reminder.failed("second", T0);
        selected(reminder);
        when(delivery.send(any(), anyString(), anyString(), anyString())).thenThrow(new IllegalStateException("still down"));
        worker(true).sendDue();
        assertThat(reminder.status()).isEqualTo(OutcomeReminder.Status.FAILED);
        assertThat(reminder.attemptCount()).isEqualTo(3);
    }
}
