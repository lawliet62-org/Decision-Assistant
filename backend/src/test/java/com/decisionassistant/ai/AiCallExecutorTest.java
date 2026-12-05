package com.decisionassistant.ai;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

@Timeout(10)
class AiCallExecutorTest {

    private AiCallExecutor executor = executor(Duration.ofSeconds(5));

    private static AiCallExecutor executor(Duration timeout) {
        return new AiCallExecutor(new AiProperties(true, "gemini", "fixture-model", timeout));
    }

    @AfterEach
    void close() {
        executor.close();
        Thread.interrupted();
    }

    @Test
    void returnsProviderResult() {
        assertThat(executor.call(() -> "proposal")).isEqualTo("proposal");
    }

    @Test
    void timeoutFailsTheCallAndInterruptsTheRunningProviderTask() throws Exception {
        executor.close();
        executor = executor(Duration.ofMillis(300));
        var started = new CountDownLatch(1);
        var interrupted = new CountDownLatch(1);
        var never = new CountDownLatch(1);

        assertThatThrownBy(() -> executor.call(() -> {
            started.countDown();
            try {
                never.await();
                return "late";
            } catch (InterruptedException exception) {
                interrupted.countDown();
                throw exception;
            }
        }))
                .isInstanceOf(AiInvocationException.class)
                .hasMessageContaining("timed out")
                .hasCauseInstanceOf(java.util.concurrent.TimeoutException.class);
        // 시간 초과 후 provider 작업을 취소해 응답 대기를 계속하지 않는다.
        // 작업이 제한시간 안에 시작되지 못해 먼저 취소된 경우는 interrupt를 확인할 대상이 없다.
        if (started.getCount() == 0) {
            assertThat(interrupted.await(5, TimeUnit.SECONDS)).isTrue();
        }
    }

    @Test
    void providerFailureKeepsTheCauseAndIsNotRetried() {
        var calls = new AtomicInteger();
        var failure = new IllegalStateException("provider rejected request");

        assertThatThrownBy(() -> executor.call(() -> {
            calls.incrementAndGet();
            throw failure;
        }))
                .isInstanceOf(AiInvocationException.class)
                .hasMessageContaining("provider rejected request")
                .cause().isSameAs(failure);
        assertThat(calls).hasValue(1);
    }

    @Test
    void checkedProviderExceptionIsConverted() {
        var failure = new IOException("connection reset");

        assertThatThrownBy(() -> executor.call(() -> { throw failure; }))
                .isInstanceOf(AiInvocationException.class)
                .cause().isSameAs(failure);
    }

    @Test
    void interruptedCallerFailsAndKeepsItsInterruptFlag() {
        var never = new CountDownLatch(1);
        Thread.currentThread().interrupt();

        assertThatThrownBy(() -> executor.call(() -> {
            never.await();
            return "late";
        }))
                .isInstanceOf(AiInvocationException.class)
                .hasMessageContaining("interrupted")
                .hasCauseInstanceOf(InterruptedException.class);
        assertThat(Thread.interrupted()).isTrue();
    }
}
