package com.decisionassistant.secrets;

import com.google.api.gax.rpc.ApiException;
import com.google.api.gax.rpc.StatusCode;
import com.google.auth.oauth2.ExternalAccountCredentials;
import com.google.auth.oauth2.ImpersonatedCredentials;
import com.google.auth.oauth2.ComputeEngineCredentials;
import com.google.auth.oauth2.GoogleCredentials;
import com.google.auth.oauth2.UserCredentials;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;

import static org.assertj.core.api.Assertions.*;

class GcpSecretLoaderTest {
    @Test void boundsCredentialDiscoveryAsWellAsRpcTime() {
        assertThatThrownBy(() -> GcpSecretLoader.withinDeadline(() -> {
            new CountDownLatch(1).await();
            return "never";
        }, Duration.ofMillis(25))).hasMessageContaining("TIMEOUT").hasNoCause();
    }

    @Test void errorsDoNotRetainSensitiveSdkMessages() {
        assertThatThrownBy(() -> GcpSecretLoader.withinDeadline(() -> {
            throw new IOException("sensitive-fixture");
        }, Duration.ofSeconds(1))).hasMessageContaining("AUTHENTICATION_OR_CLIENT_UNAVAILABLE")
                .hasMessageNotContaining("sensitive-fixture").hasNoCause();
    }

    @Test void returnsValuesOnlyOnSuccess() {
        assertThat(GcpSecretLoader.withinDeadline(() -> "fake-value", Duration.ofSeconds(1))).isEqualTo("fake-value");
    }

    @Test void retriesOnlyTransientFailuresAtMostOnce() throws Exception {
        var call = GcpSecretLoader.settings().accessSecretVersionSettings();
        assertThat(call.getRetryableCodes()).containsExactlyInAnyOrder(StatusCode.Code.UNAVAILABLE, StatusCode.Code.DEADLINE_EXCEEDED);
        assertThat(call.getRetrySettings().getMaxAttempts()).isEqualTo(2);
        assertThat(call.getRetrySettings().getMaxRpcTimeoutDuration()).isEqualTo(Duration.ofSeconds(5));
    }

    @Test void developerCredentialsCannotBeUsedAsProductionIdentity() {
        var user = UserCredentials.newBuilder().setClientId("fake-id").setClientSecret("fake-secret")
                .setRefreshToken("fake-refresh").build();
        assertThatCode(() -> GcpSecretLoader.validateIdentity(user, true)).doesNotThrowAnyException();
        assertThatThrownBy(() -> GcpSecretLoader.validateIdentity(user, false)).hasMessageContaining("IDENTITY_TYPE_NOT_ALLOWED");
        assertThatCode(() -> GcpSecretLoader.validateIdentity(ComputeEngineCredentials.create(), false)).doesNotThrowAnyException();
        assertThatThrownBy(() -> GcpSecretLoader.validateIdentity(GoogleCredentials.newBuilder().build(), true))
                .hasMessageContaining("IDENTITY_TYPE_NOT_ALLOWED");
    }

    @ParameterizedTest
    @EnumSource(value = StatusCode.Code.class, names = {"PERMISSION_DENIED", "NOT_FOUND", "FAILED_PRECONDITION", "UNAVAILABLE"})
    void sdkStatusFailuresBecomeSafeCodesWithoutTheSdkMessage(StatusCode.Code code) {
        var status = new StatusCode() {
            @Override public Code getCode() { return code; }
            @Override public Object getTransportCode() { return code.name(); }
        };
        assertThatThrownBy(() -> GcpSecretLoader.withinDeadline(() -> {
            throw new ApiException("sensitive-fixture projects/x/secrets/y", new IOException("sensitive-fixture"), status, false);
        }, Duration.ofSeconds(5)))
                .isInstanceOf(SecretBootstrapException.class)
                .hasMessageContaining("GCP_" + code.name())
                .hasMessageNotContaining("sensitive-fixture").hasNoCause();
    }

    @Test void safeBootstrapFailureFromTheWorkIsPassedThrough() {
        var failure = new SecretBootstrapException("IDENTITY_TYPE_NOT_ALLOWED");
        assertThatThrownBy(() -> GcpSecretLoader.withinDeadline(() -> { throw failure; }, Duration.ofSeconds(5)))
                .isSameAs(failure);
    }

    @Test void interruptedBootstrapFailsSafelyAndKeepsTheInterruptFlag() {
        var blocked = new CountDownLatch(1);
        Thread.currentThread().interrupt();
        try {
            assertThatThrownBy(() -> GcpSecretLoader.withinDeadline(() -> {
                blocked.await();
                return "never";
            }, Duration.ofSeconds(5))).hasMessageContaining("INTERRUPTED").hasNoCause();
            assertThat(Thread.currentThread().isInterrupted()).isTrue();
        } finally {
            Thread.interrupted();
        }
    }

    @Test void timeoutCancelsTheRunningWork() throws Exception {
        var started = new CountDownLatch(1);
        var cancelled = new CountDownLatch(1);
        assertThatThrownBy(() -> GcpSecretLoader.withinDeadline(() -> {
            started.countDown();
            try {
                new CountDownLatch(1).await();
            } catch (InterruptedException interrupted) {
                cancelled.countDown();
            }
            return "never";
        }, Duration.ofMillis(300))).hasMessageContaining("TIMEOUT");
        // 작업이 제한시간 안에 시작되지 못해 먼저 취소된 경우는 취소 전달을 확인할 대상이 없다.
        if (started.getCount() == 0) {
            assertThat(cancelled.await(5, TimeUnit.SECONDS)).as("작업 thread에 취소가 전달된다").isTrue();
        }
    }

    @Test void localImpersonationIsAllowedOnlyFromDeveloperCredentials() {
        var user = UserCredentials.newBuilder().setClientId("fake-id").setClientSecret("fake-secret")
                .setRefreshToken("fake-refresh").build();
        var fromUser = ImpersonatedCredentials.create(user, "fixture@fake-project.iam.gserviceaccount.com",
                null, List.of("https://www.googleapis.com/auth/cloud-platform"), 300);
        var fromCompute = ImpersonatedCredentials.create(ComputeEngineCredentials.create(),
                "fixture@fake-project.iam.gserviceaccount.com", null, List.of("https://www.googleapis.com/auth/cloud-platform"), 300);

        assertThatCode(() -> GcpSecretLoader.validateIdentity(fromUser, true)).doesNotThrowAnyException();
        assertThatThrownBy(() -> GcpSecretLoader.validateIdentity(fromCompute, true))
                .hasMessageContaining("IDENTITY_TYPE_NOT_ALLOWED");
        assertThatThrownBy(() -> GcpSecretLoader.validateIdentity(fromUser, false))
                .hasMessageContaining("IDENTITY_TYPE_NOT_ALLOWED");
        assertThatThrownBy(() -> GcpSecretLoader.validateIdentity(fromCompute, false))
                .hasMessageContaining("IDENTITY_TYPE_NOT_ALLOWED");
        assertThatThrownBy(() -> GcpSecretLoader.validateIdentity(ComputeEngineCredentials.create(), true))
                .hasMessageContaining("IDENTITY_TYPE_NOT_ALLOWED");
    }

    @Test void workloadIdentityFederationIsAProductionIdentityOnly() throws Exception {
        var config = """
                {"type":"external_account",
                 "audience":"//iam.googleapis.com/projects/123/locations/global/workloadIdentityPools/fake/providers/fake",
                 "subject_token_type":"urn:ietf:params:oauth:token-type:jwt",
                 "token_url":"https://sts.googleapis.com/v1/token",
                 "credential_source":{"file":"/nonexistent/fake-token"}}""";
        var federated = ExternalAccountCredentials.fromStream(new ByteArrayInputStream(config.getBytes(StandardCharsets.UTF_8)));

        assertThatCode(() -> GcpSecretLoader.validateIdentity(federated, false)).doesNotThrowAnyException();
        assertThatThrownBy(() -> GcpSecretLoader.validateIdentity(federated, true))
                .hasMessageContaining("IDENTITY_TYPE_NOT_ALLOWED");
    }
}
