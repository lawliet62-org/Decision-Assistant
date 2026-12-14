package com.decisionassistant.decision;

import com.decisionassistant.common.NotFoundException;
import com.decisionassistant.identity.CurrentUser;
import com.decisionassistant.identity.CurrentUserProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/** 실행 기록 변경은 현재 사용자가 소유한, 휴지통에 없는 결정의 잠금을 얻은 뒤에만 실행된다(BR-OWN-01). */
class DecisionTaskWriterTest {
    private static final UUID OWNER = UUID.fromString("00000000-0000-0000-0000-0000000000bb");

    private final DecisionRepository decisions = mock(DecisionRepository.class);
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final DecisionTaskWriter writer = new DecisionTaskWriter(decisions, currentUser);

    @BeforeEach
    void setUp() {
        when(currentUser.current()).thenReturn(new CurrentUser(OWNER, "owner@example.com", "Owner"));
    }

    @Test
    void decisionThatTheCurrentUserCannotLockIsNotFoundAndTheActionNeverRuns() {
        var id = UUID.randomUUID();
        when(decisions.lockByIdAndOwner(any(), any())).thenReturn(Optional.empty());
        var ran = new AtomicBoolean();
        assertThatThrownBy(() -> writer.write(id, decision -> { ran.set(true); return "실행됨"; }))
                .isInstanceOf(NotFoundException.class);
        assertThat(ran).isFalse();
        verify(decisions).lockByIdAndOwner(id, OWNER);
    }

    @Test
    void actionReceivesTheLockedDecisionOfTheCurrentUserAndItsResultIsReturned() {
        var decision = new Decision(OWNER, "잠금", DecisionTypes.TemplateKey.LAPTOP, "laptop-v2", Instant.parse("2026-11-01T00:00:00Z"));
        when(decisions.lockByIdAndOwner(decision.id(), OWNER)).thenReturn(Optional.of(decision));
        String result = writer.write(decision.id(), locked -> locked == decision ? locked.title() : "다른 결정");
        assertThat(result).isEqualTo("잠금");
        verify(decisions).lockByIdAndOwner(decision.id(), OWNER);
    }
}
