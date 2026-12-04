package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

import static com.decisionassistant.decision.DecisionTypes.TemplateKey.*;
import static com.decisionassistant.guidance.DiscoveryContracts.*;
import static org.assertj.core.api.Assertions.assertThat;

/** BR-DISC-03, BR-CMP-01: 대상별 판정, 다른 대상 근거 비적용, 누락·모호·상충은 UNKNOWN과 사유로 보존한다. */
class CompatibilityMatcherTest {
    private static final String URL = "https://www.lge.co.kr/product/notebook/model8";
    private static final OfficialOffer VERIFIED = new OfficialOffer(URL, "LG전자", new BigDecimal("1000"), "KRW", null,
            Instant.parse("2026-12-01T00:00:00Z"), "판매가", OfficialStorePolicy.VERSION);

    private static ProductFact fact(String name, String value) {
        return new ProductFact(name, value, URL, value, Instant.parse("2026-12-01T00:00:00Z"), "UNREVIEWED");
    }

    @Test void notCheckedWithoutARequestedTargetOrAVerifyingPolicy() {
        var facts = List.of(fact("호환성", "iOS 지원"));
        assertThat(CompatibilityMatcher.check(EARBUDS, null, facts, VERIFIED)).isNull();
        assertThat(CompatibilityMatcher.check(EARBUDS, null, facts, null, true)).isNull();
        assertThat(CompatibilityMatcher.check(EARBUDS, "iOS", facts, null)).isNull();
        var oldPolicy = new OfficialOffer(URL, "LG전자", BigDecimal.ONE, "KRW", null, null, "판매가", "official-kr-v1");
        assertThat(CompatibilityMatcher.check(EARBUDS, "iOS", facts, oldPolicy)).isNull();
        assertThat(CompatibilityMatcher.check(EARBUDS, "iOS", facts, VERIFIED).status()).isEqualTo(RequirementStatus.MEETS);
        assertThat(CompatibilityMatcher.check(EARBUDS, "iOS", facts, null, true).status()).isEqualTo(RequirementStatus.MEETS);
    }

    @Test void androidEvidenceIsNeverAppliedToIos() {
        var android = CompatibilityMatcher.check(EARBUDS, "iOS", List.of(fact("호환성", "Android 지원")), VERIFIED);
        assertThat(android.status()).isEqualTo(RequirementStatus.UNKNOWN);
        assertThat(android.unknownReason()).isEqualTo(UnknownReason.MISSING);
        assertThat(android.facts()).isEmpty();
        var korean = CompatibilityMatcher.check(EARBUDS, "iOS", List.of(fact("호환성", "안드로이드 지원")), VERIFIED);
        assertThat(korean.unknownReason()).isEqualTo(UnknownReason.MISSING);
        var reverse = CompatibilityMatcher.check(EARBUDS, "Android", List.of(fact("호환성", "iOS 지원")), VERIFIED);
        assertThat(reverse.unknownReason()).isEqualTo(UnknownReason.MISSING);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Android|안드로이드 지원|MEETS",
            "Android|android 호환|MEETS",
            "iOS|IOS 연결 지원|MEETS",
            "iOS|iOS 미지원|BELOW",
            "iOS|iOS 지원 예정|UNKNOWN",
            "iOS|iOS 일부 기능 지원|UNKNOWN",
            "iOS|iOS 지원 여부 미확인|UNKNOWN",
            "iOS|ｉＯＳ 지원|UNKNOWN",
            "iOS|iOS 전용 앱 지원|UNKNOWN",
            "멀티포인트|Multipoint Connection: Yes|MEETS",
            "멀티포인트|Multipoint Connection No|BELOW",
            "멀티포인트|멀티포인트 지원|MEETS"})
    void earbudsPlatformStatements(String target, String quote, RequirementStatus expected) {
        assertThat(CompatibilityMatcher.check(EARBUDS, target, List.of(fact("호환성", quote)), VERIFIED).status()).isEqualTo(expected);
    }

    @Test void supportAndDenialForTheSameTargetIsAConflict() {
        var check = CompatibilityMatcher.check(EARBUDS, "iOS", List.of(fact("호환성", "iOS 지원"), fact("호환성", "iOS 미지원")), VERIFIED);
        assertThat(check.status()).isEqualTo(RequirementStatus.UNKNOWN);
        assertThat(check.unknownReason()).isEqualTo(UnknownReason.CONFLICT);
        assertThat(check.facts()).hasSize(2);
        var sameQuote = CompatibilityMatcher.check(EARBUDS, "iOS", List.of(fact("호환성", "iOS 지원, iOS 미지원")), VERIFIED);
        assertThat(sameQuote.unknownReason()).isEqualTo(UnknownReason.AMBIGUOUS);
    }

    @Test void disputedOrQuotelessEvidenceIsAmbiguousNotSupport() {
        var disputed = new ProductFact("호환성", "iOS 지원", URL, "iOS 지원", null, "DISPUTED");
        assertThat(CompatibilityMatcher.check(EARBUDS, "iOS", List.of(disputed), VERIFIED).unknownReason()).isEqualTo(UnknownReason.AMBIGUOUS);
        var noQuote = new ProductFact("호환성", "iOS 지원", URL, null, null, "UNREVIEWED");
        assertThat(CompatibilityMatcher.check(EARBUDS, "iOS", List.of(noQuote), VERIFIED).unknownReason()).isEqualTo(UnknownReason.AMBIGUOUS);
        var noValue = new ProductFact("호환성", null, URL, "iOS 지원", null, "UNREVIEWED");
        assertThat(CompatibilityMatcher.check(EARBUDS, "iOS", List.of(noValue), VERIFIED).unknownReason()).isEqualTo(UnknownReason.AMBIGUOUS);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Windows|Windows 11 Home|MEETS",
            "Windows|windows 11|MEETS",
            "macOS|Windows 11 Home|BELOW",
            "Windows|Windows 11 또는 FreeDOS|UNKNOWN",
            "Windows|Windows 11 선택 가능|UNKNOWN",
            "Windows|Windows 11, macOS|UNKNOWN",
            "Windows|Windows 앱 지원|UNKNOWN",
            "Windows|미확인|UNKNOWN",
            "Windows|FreeDOS|UNKNOWN"})
    void laptopOperatingSystemNeedsOneUnconditionalPlatform(String target, String value, RequirementStatus expected) {
        var fact = new ProductFact("OS", value, URL, "운영체제: " + value, null, "UNREVIEWED");
        assertThat(CompatibilityMatcher.check(LAPTOP, target, List.of(fact), VERIFIED).status()).isEqualTo(expected);
    }

    @Test void resultIdentifiesTheCategoryLabelAndRequestedValue() {
        var earbuds = CompatibilityMatcher.check(EARBUDS, "iOS", List.of(), VERIFIED);
        assertThat(earbuds.id()).isEqualTo("compatibility");
        assertThat(earbuds.label()).isEqualTo("기본 연결·사용 호환성");
        assertThat(earbuds.requiredValue()).isEqualTo("iOS");
        assertThat(earbuds.unknownReason()).isEqualTo(UnknownReason.MISSING);
        var monitor = CompatibilityMatcher.check(MONITOR, "HDMI", List.of(fact("OS", "HDMI 입력")), VERIFIED);
        assertThat(monitor.label()).isEqualTo("필요한 호환성");
        assertThat(monitor.unknownReason()).as("모니터는 연결 단자 항목만 사용한다").isEqualTo(UnknownReason.MISSING);
    }
}
