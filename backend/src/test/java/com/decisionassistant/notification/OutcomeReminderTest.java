package com.decisionassistant.notification;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class OutcomeReminderTest {
    private static final UUID DECISION = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final Instant T0 = Instant.parse("2026-11-01T00:00:00Z");

    private static OutcomeReminder pending() {
        return new OutcomeReminder(DECISION, T0, OutcomeReminder.Channel.EMAIL, T0.minusSeconds(3600));
    }

    @Test void newReminderIsPendingWithoutAttemptsOrDeliveryResult() {
        var reminder = pending();
        assertThat(reminder.id()).isNotNull();
        assertThat(reminder.decisionId()).isEqualTo(DECISION);
        assertThat(reminder.dueAt()).isEqualTo(T0);
        assertThat(reminder.channel()).isEqualTo(OutcomeReminder.Channel.EMAIL);
        assertThat(reminder.status()).isEqualTo(OutcomeReminder.Status.PENDING);
        assertThat(reminder.attemptCount()).isZero();
        assertThat(reminder.sentAt()).isNull();
        assertThat(reminder.providerMessageId()).isNull();
        assertThat(reminder.lastError()).isNull();
        assertThat(reminder.resolutionId()).isNull();
    }

    @Test void failureRetriesAfterAttemptTimesTenMinutesAndFailsOnTheThirdAttempt() {
        var reminder = pending();
        reminder.failed("first", T0);
        assertThat(reminder.status()).isEqualTo(OutcomeReminder.Status.PENDING);
        assertThat(reminder.attemptCount()).isEqualTo(1);
        assertThat(reminder.dueAt()).isEqualTo(T0.plusSeconds(600));
        assertThat(reminder.lastError()).isEqualTo("first");

        var second = T0.plusSeconds(600);
        reminder.failed("second", second);
        assertThat(reminder.status()).isEqualTo(OutcomeReminder.Status.PENDING);
        assertThat(reminder.attemptCount()).isEqualTo(2);
        assertThat(reminder.dueAt()).isEqualTo(second.plusSeconds(1200));

        reminder.failed("third", second.plusSeconds(1200));
        assertThat(reminder.status()).isEqualTo(OutcomeReminder.Status.FAILED);
        assertThat(reminder.attemptCount()).isEqualTo(3);
        assertThat(reminder.dueAt()).isEqualTo(second.plusSeconds(1200));
        assertThat(reminder.lastError()).isEqualTo("third");
    }

    @Test void sentKeepsProviderResultAndClearsThePreviousError() {
        var reminder = pending();
        reminder.failed("temporary", T0);
        reminder.sent("message-1", T0.plusSeconds(700));
        assertThat(reminder.status()).isEqualTo(OutcomeReminder.Status.SENT);
        assertThat(reminder.providerMessageId()).isEqualTo("message-1");
        assertThat(reminder.sentAt()).isEqualTo(T0.plusSeconds(700));
        assertThat(reminder.lastError()).isNull();
        assertThat(reminder.attemptCount()).isEqualTo(1);
    }

    @Test void rescheduleReturnsToPendingAtTheNewTimeAndClearsTheError() {
        var reminder = pending();
        reminder.failed("temporary", T0);
        reminder.reschedule(T0.plusSeconds(86_400));
        assertThat(reminder.status()).isEqualTo(OutcomeReminder.Status.PENDING);
        assertThat(reminder.dueAt()).isEqualTo(T0.plusSeconds(86_400));
        assertThat(reminder.lastError()).isNull();
    }

    @Test void completeAndSkipChangeTheStatusWithoutChangingTheSchedule() {
        var completed = pending();
        completed.complete();
        assertThat(completed.status()).isEqualTo(OutcomeReminder.Status.COMPLETED);
        assertThat(completed.dueAt()).isEqualTo(T0);
        var skipped = pending();
        skipped.skip();
        assertThat(skipped.status()).isEqualTo(OutcomeReminder.Status.SKIPPED);
        assertThat(skipped.dueAt()).isEqualTo(T0);
    }

    @Test void resolutionLinkIsStored() {
        var reminder = pending();
        var resolution = UUID.randomUUID();
        reminder.resolution(resolution);
        assertThat(reminder.resolutionId()).isEqualTo(resolution);
    }
}
