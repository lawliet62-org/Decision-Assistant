package com.decisionassistant.guidance;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.time.Instant;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static com.decisionassistant.guidance.DiscoveryContracts.ProductFact;
import static org.assertj.core.api.Assertions.assertThat;

/** 모든 제품별 사양 verifier에 공통인 입력 경계: 빈 응답, 2,000,000자 상한, 같은 사양 영역의 중복. */
class SpecificationVerifierInputsTest {
    private static final int LIMIT = 2_000_000;

    record Verifier(String name, Predicate<String> matches, String page) {
        @Override public String toString() { return name; }
    }

    private static ProductFact fact(String name, String value, String url, String quote) {
        return new ProductFact(name, value, url, quote, Instant.parse("2026-01-01T00:00:00Z"), "UNREVIEWED");
    }

    static Stream<Verifier> verifiers() {
        var jblAnc = fact("ANC 지원", "지원", JblTuneBeam2Verifier.SPEC_URL, JblTuneBeam2Verifier.ANC_QUOTE);
        var jblAndroid = fact("호환성", "Android", JblTuneBeam2Verifier.SPEC_URL, JblTuneBeam2Verifier.ANDROID_QUOTE);
        var samsungAnc = fact("ANC 지원", "지원", SamsungBuds4Verifier.URL, SamsungBuds4Verifier.ANC_QUOTE);
        var samsungBasic = fact("호환성", "Android/iOS", SamsungBuds4Verifier.URL, SamsungBuds4Verifier.BASIC_QUOTE);
        return Stream.of(
                new Verifier("QCY T13 Pro ANC", QcySpecificationVerifier::matchesAnc, SpecificationPages.T13_PRO),
                new Verifier("QCY T13 Pro 방수", h -> QcySpecificationVerifier.matches(h, "QCY T13 Pro", "Water Resistance Range", "IPX4"), SpecificationPages.T13_PRO),
                new Verifier("QCY T13 Pro 호환성", h -> QcySpecificationVerifier.matches(h, "QCY T13 Pro", "Compatible Systems", "iOS / Android"), SpecificationPages.T13_PRO),
                new Verifier("HT19 ANC", QcySpecificationVerifier::matchesHt19ModelAndAnc, SpecificationPages.HT19),
                new Verifier("HT19 방수", QcySpecificationVerifier::matchesHt19WaterResistance, SpecificationPages.HT19),
                new Verifier("HT08 ANC", QcySpecificationVerifier::matchesHt08Anc, SpecificationPages.HT08),
                new Verifier("HT16 ANC", QcySpecificationVerifier::matchesHt16Anc, SpecificationPages.qcyStore("990", SpecificationPages.HT16_NAME)),
                new Verifier("HT10 ANC", QcySpecificationVerifier::matchesHt10Anc, SpecificationPages.qcyStore("924", SpecificationPages.HT10_NAME)),
                new Verifier("T17 형태", QcySpecificationVerifier::matchesT17AppForm, SpecificationPages.qcyStore("563", SpecificationPages.T17_NAME)),
                new Verifier("T29 형태", QcySpecificationVerifier::matchesT29Form, SpecificationPages.qcyStore("709", SpecificationPages.T29_NAME)),
                new Verifier("HT20 형태", QcySpecificationVerifier::matchesHt20Form, SpecificationPages.qcyStore("1028", SpecificationPages.HT20_NAME)),
                new Verifier("CT06 형태", QcySpecificationVerifier::matchesCt06Form, SpecificationPages.qcyStore("994", SpecificationPages.CT06_NAME)),
                new Verifier("AirPods Pro 3 ANC", h -> AppleSpecificationVerifier.matches(h, "ANC 지원"), SpecificationPages.APPLE_PRO3),
                new Verifier("AirPods Pro 3 방수", h -> AppleSpecificationVerifier.matches(h, "방수"), SpecificationPages.APPLE_PRO3),
                new Verifier("AirPods Pro 3 호환성", h -> AppleSpecificationVerifier.matches(h, "호환성"), SpecificationPages.APPLE_PRO3),
                new Verifier("AirPods 5 ANC", h -> AppleSpecificationVerifier.matchesAirpods5(h, "ANC 지원"), SpecificationPages.APPLE_5),
                new Verifier("AirPods 5 방수", h -> AppleSpecificationVerifier.matchesAirpods5(h, "방수"), SpecificationPages.APPLE_5),
                new Verifier("AirPods 5 호환성", h -> AppleSpecificationVerifier.matchesAirpods5(h, "호환성"), SpecificationPages.APPLE_5),
                new Verifier("MOTIF II ANC", MarshallSpecificationVerifier::matches, SpecificationPages.MOTIF),
                new Verifier("MINOR IV 방수", MarshallSpecificationVerifier::matchesMinorIvWater, SpecificationPages.MINOR_IV),
                new Verifier("MOMENTUM TW5 ANC", h -> SennheiserSpecificationVerifier.matches(h, "ANC 지원"), SpecificationPages.SENNHEISER),
                new Verifier("MOMENTUM TW5 방수", h -> SennheiserSpecificationVerifier.matches(h, "방수"), SpecificationPages.SENNHEISER),
                new Verifier("P31i ANC", AnkerP31iSpecificationVerifier::matches, SpecificationPages.P31I),
                new Verifier("에어로클립 형태", AnkerAeroclipSpecificationVerifier::matches, SpecificationPages.AEROCLIP),
                new Verifier("Liberty 5 ANC", AnkerLibertySpecificationVerifier::matches, SpecificationPages.LIBERTY),
                new Verifier("Liberty 5 멀티포인트", AnkerLibertySpecificationVerifier::matchesMultipoint, SpecificationPages.LIBERTY),
                new Verifier("Liberty 5 Pro 방수", AnkerLibertyProSpecificationVerifier::matches, SpecificationPages.LIBERTY_PRO),
                new Verifier("Liberty 5 Pro ANC", AnkerLibertyProSpecificationVerifier::matchesAnc, SpecificationPages.LIBERTY_PRO),
                new Verifier("P41i ANC", AnkerP41iVerifier::specification, AnkerP41iVerifierTest.spec()),
                new Verifier("ATH-SQ1TW2NC ANC", AudioTechnicaSpecificationRefreshWorker::matches, SpecificationPages.AUDIO_TECHNICA_SQ1),
                new Verifier("ATH-AC5TW 형태", AudioTechnicaAc5SpecificationRefreshWorker::matches, SpecificationPages.AUDIO_TECHNICA_AC5),
                new Verifier("Bose QC Earbuds ANC", BoseQcSpecificationRefreshWorker::matches, BoseQcSpecificationTest.HTML),
                new Verifier("JBL ANC", h -> JblTuneBeam2Verifier.specification(h, jblAnc), JblTuneBeam2VerifierTest.SPEC_HTML),
                new Verifier("JBL Android", h -> JblTuneBeam2Verifier.specification(h, jblAndroid), JblTuneBeam2VerifierTest.SPEC_HTML),
                new Verifier("버즈4 ANC", h -> SamsungBuds4Verifier.specification(h, samsungAnc), SamsungBuds4VerifierTest.SPEC_HTML),
                new Verifier("버즈4 기본 연결", h -> SamsungBuds4Verifier.specification(h, samsungBasic), SamsungBuds4VerifierTest.SPEC_HTML));
    }

    private static String padded(String page, int length) {
        var filler = length - page.length() - "<!---->".length();
        assertThat(filler).isPositive();
        var result = page + "<!--" + "x".repeat(filler) + "-->";
        assertThat(result).hasSize(length);
        return result;
    }

    @ParameterizedTest @MethodSource("verifiers")
    void acceptsTheOfficialPageAndRejectsMissingResponses(Verifier v) {
        assertThat(v.matches().test(v.page())).isTrue();
        assertThat(v.matches().test(null)).isFalse();
        assertThat(v.matches().test("")).isFalse();
        assertThat(v.matches().test("   ")).isFalse();
        assertThat(v.matches().test("<html><head><title>점검 중</title></head><body>잠시 후 다시 시도</body></html>")).isFalse();
    }

    @ParameterizedTest @MethodSource("verifiers")
    void acceptsUpToTwoMillionCharactersAndRejectsLonger(Verifier v) {
        assertThat(v.matches().test(padded(v.page(), LIMIT))).isTrue();
        assertThat(v.matches().test(padded(v.page(), LIMIT + 1))).isFalse();
    }

    @ParameterizedTest @MethodSource("verifiers")
    void sameSpecificationAreaRepeatedOnThePageIsAmbiguous(Verifier v) {
        assertThat(v.matches().test(v.page() + v.page())).isFalse();
    }
}
