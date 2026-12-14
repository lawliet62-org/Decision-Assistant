package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.json.JsonMapper;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.BiPredicate;
import java.util.function.Predicate;
import java.util.stream.Stream;

import static com.decisionassistant.guidance.DiscoveryContracts.ProductFact;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.argumentSet;

/** 가격 verifier class에 함께 있는 JBL·삼성·Sony의 사양 경로(supports, specification). */
class RetailSpecificationVerifierTest {
    private static final Instant AT = Instant.parse("2026-01-01T00:00:00Z");
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private static ProductFact fact(String name, String value, String url, String quote) {
        return new ProductFact(name, value, url, quote, AT, "UNREVIEWED");
    }

    static final ProductFact JBL_ANC = fact("ANC 지원", "지원", JblTuneBeam2Verifier.SPEC_URL, JblTuneBeam2Verifier.ANC_QUOTE);
    static final ProductFact JBL_ANDROID = fact("호환성", "Android", JblTuneBeam2Verifier.SPEC_URL, JblTuneBeam2Verifier.ANDROID_QUOTE);
    static final ProductFact SAMSUNG_ANC = fact("ANC 지원", "지원", SamsungBuds4Verifier.URL, SamsungBuds4Verifier.ANC_QUOTE);
    static final ProductFact SAMSUNG_BASIC = fact("호환성", "Android/iOS", SamsungBuds4Verifier.URL, SamsungBuds4Verifier.BASIC_QUOTE);
    static final ProductFact SONY_ANC = fact("ANC 지원", "지원", SonyC710nVerifier.SPEC_URL, SonyC710nVerifier.ANC_QUOTE);
    static final ProductFact SONY_CONNECTION = fact("호환성", "Android/iPhone", SonyC710nVerifier.CONNECTION_URL, SonyC710nVerifier.CONNECTION_QUOTE);

    static final String SONY_SPEC = "<title>WF-C710N 무선 노이즈 캔슬링 이어폰 | 30시간 배터리 | 소니코리아</title>"
            + "<link rel='canonical' href='" + SonyC710nVerifier.SPEC_URL + "'><p>" + SonyC710nVerifier.ANC_QUOTE + "</p>";
    static final String SONY_FIRMWARE = "<title>펌웨어 업데이트 버전 1.0.5 | Sony KR</title>"
            + "<link rel='canonical' href='" + SonyC710nVerifier.CONNECTION_URL + "'><h1>WF-C710N용 펌웨어 업데이트 1.0.5</h1>"
            + "<p>" + SonyC710nVerifier.CONNECTION_QUOTE + "</p>";

    private static String bundle(String spec, String firmware) {
        var pages = new java.util.LinkedHashMap<String, String>();
        if (spec != null) pages.put(SonyC710nVerifier.SPEC_URL, spec);
        if (firmware != null) pages.put(SonyC710nVerifier.CONNECTION_URL, firmware);
        return JSON.writeValueAsString(pages);
    }

    record Owner(String name, Predicate<ProductFact> supports, List<ProductFact> facts) {
        @Override public String toString() { return name; }
    }

    static Stream<Owner> owners() {
        return Stream.of(new Owner("JBL", JblTuneBeam2Verifier::supports, List.of(JBL_ANC, JBL_ANDROID)),
                new Owner("삼성", SamsungBuds4Verifier::supports, List.of(SAMSUNG_ANC, SAMSUNG_BASIC)),
                new Owner("Sony", SonyC710nVerifier::supports, List.of(SONY_ANC, SONY_CONNECTION)));
    }

    @Test void supportedFactsAreExactlyTheRegisteredManifestFacts() throws Exception {
        try (var stream = getClass().getResourceAsStream("/catalog/earbuds.json")) {
            var entries = new tools.jackson.databind.ObjectMapper().readValue(stream, CatalogImporter.Entry[].class);
            var registered = new ArrayList<String>();
            for (var entry : entries) for (var f : entry.facts()) {
                var e = f.evidence();
                var key = entry.id() + " " + e.name();
                if (JblTuneBeam2Verifier.supports(e)) registered.add("JBL " + key);
                if (SamsungBuds4Verifier.supports(e)) registered.add("삼성 " + key);
                if (SonyC710nVerifier.supports(e)) registered.add("Sony " + key);
            }
            assertThat(registered).containsExactlyInAnyOrder(
                    "JBL jbl-tune-beam2-black ANC 지원", "JBL jbl-tune-beam2-black 호환성",
                    "삼성 samsung-galaxy-buds4-white ANC 지원", "삼성 samsung-galaxy-buds4-white 호환성",
                    "Sony sony-wf-c710n-glass-blue ANC 지원", "Sony sony-wf-c710n-glass-blue 호환성");
        }
    }

    @ParameterizedTest @MethodSource("owners")
    void anyChangeToSourceValueQuoteOrNameIsUnsupported(Owner owner) {
        for (var f : owner.facts()) {
            assertThat(owner.supports().test(f)).isTrue();
            var accepted = SpecificationRefreshWorkersTest.variants(f).entrySet().stream()
                    .filter(v -> owner.supports().test(v.getValue())).map(Map.Entry::getKey).toList();
            assertThat(accepted).as(f.name()).isEmpty();
        }
        // 다른 사양 항목의 인용·출처와 섞인 조합도 받지 않는다.
        var anc = owner.facts().get(0);
        var other = owner.facts().get(1);
        assertThat(owner.supports().test(fact(anc.name(), anc.value(), anc.sourceUrl(), other.quote()))).isFalse();
        assertThat(owner.supports().test(fact(other.name(), other.value(), other.sourceUrl(), anc.quote()))).isFalse();
        assertThat(owner.supports().test(fact(anc.name(), other.value(), anc.sourceUrl(), anc.quote()))).isFalse();
    }

    @Test void otherRetailersFactsAreNotSupported() {
        assertThat(JblTuneBeam2Verifier.supports(SAMSUNG_ANC)).isFalse();
        assertThat(JblTuneBeam2Verifier.supports(SONY_ANC)).isFalse();
        assertThat(SamsungBuds4Verifier.supports(JBL_ANC)).isFalse();
        assertThat(SamsungBuds4Verifier.supports(SONY_CONNECTION)).isFalse();
        assertThat(SonyC710nVerifier.supports(JBL_ANDROID)).isFalse();
        assertThat(SonyC710nVerifier.supports(SAMSUNG_BASIC)).isFalse();
        // Sony 두 사양은 출처가 서로 다르다. 같은 인용을 다른 Sony 출처로 바꾸면 받지 않는다.
        assertThat(SonyC710nVerifier.supports(fact("ANC 지원", "지원", SonyC710nVerifier.CONNECTION_URL, SonyC710nVerifier.ANC_QUOTE))).isFalse();
        assertThat(SonyC710nVerifier.supports(fact("호환성", "Android/iPhone", SonyC710nVerifier.SPEC_URL, SonyC710nVerifier.CONNECTION_QUOTE))).isFalse();
    }

    @Test void validPageIsNotEnoughWhenTheFactIsNotSupported() {
        var page = JblTuneBeam2VerifierTest.SPEC_HTML;
        assertThat(JblTuneBeam2Verifier.specification(page, JBL_ANC)).isTrue();
        assertThat(JblTuneBeam2Verifier.specification(page, fact("ANC 지원", "미지원", JblTuneBeam2Verifier.SPEC_URL, JblTuneBeam2Verifier.ANC_QUOTE))).isFalse();
        assertThat(JblTuneBeam2Verifier.specification(page, fact("호환성", "iOS", JblTuneBeam2Verifier.SPEC_URL, JblTuneBeam2Verifier.ANDROID_QUOTE))).isFalse();
        var samsung = SamsungBuds4VerifierTest.SPEC_HTML;
        assertThat(SamsungBuds4Verifier.specification(samsung, SAMSUNG_BASIC)).isTrue();
        assertThat(SamsungBuds4Verifier.specification(samsung, fact("호환성", "iOS", SamsungBuds4Verifier.URL, SamsungBuds4Verifier.BASIC_QUOTE))).isFalse();
        assertThat(SonyC710nVerifier.specification(bundle(SONY_SPEC, SONY_FIRMWARE), SONY_ANC)).isTrue();
        assertThat(SonyC710nVerifier.specification(bundle(SONY_SPEC, SONY_FIRMWARE), fact("ANC 지원", "미지원", SonyC710nVerifier.SPEC_URL, SonyC710nVerifier.ANC_QUOTE))).isFalse();
        for (var f : List.of(JBL_ANC, JBL_ANDROID, SAMSUNG_ANC, SAMSUNG_BASIC, SONY_ANC, SONY_CONNECTION)) {
            assertThat(JblTuneBeam2Verifier.specification(null, f)).isFalse();
            assertThat(SamsungBuds4Verifier.specification(null, f)).isFalse();
            assertThat(SonyC710nVerifier.specification(null, f)).isFalse();
        }
    }

    @ParameterizedTest @ValueSource(strings = {"미지원", "지원하지 않습니다", "지원하지  않음", "not supported", "Unsupported"})
    void jblQuoteParagraphWithNegationIsRejected(String negation) {
        var page = JblTuneBeam2VerifierTest.SPEC_HTML.replace(JblTuneBeam2Verifier.ANC_QUOTE + "</p>", JblTuneBeam2Verifier.ANC_QUOTE + " " + negation + "</p>");
        assertThat(JblTuneBeam2Verifier.specification(page, JBL_ANC)).isFalse();
        // 부정 문구는 그 문단에만 적용한다. Android 문단은 그대로 확인된다.
        assertThat(JblTuneBeam2Verifier.specification(page, JBL_ANDROID)).isTrue();
    }

    static Stream<Arguments> rejectedPages() {
        var jbl = JblTuneBeam2VerifierTest.SPEC_HTML;
        BiPredicate<String, ProductFact> j = JblTuneBeam2Verifier::specification;
        var samsung = SamsungBuds4VerifierTest.SPEC_HTML;
        BiPredicate<String, ProductFact> s = SamsungBuds4Verifier::specification;
        return Stream.of(
                argumentSet("JBL title 다름", j, JBL_ANC, jbl, jbl.replace(JblTuneBeam2Verifier.SPEC_TITLE, "JBL Tune Beam 2 | 이벤트")),
                argumentSet("JBL 제품명 h1 2개", j, JBL_ANC, jbl, jbl + "<h1 itemprop='name'>JBL Tune Beam 2</h1>"),
                argumentSet("JBL canonical 다른 지역", j, JBL_ANC, jbl, jbl.replace("https://kr.jbl.com/", "https://www.jbl.com/")),
                argumentSet("JBL canonical 2개", j, JBL_ANC, jbl, jbl + "<link rel='canonical' href='" + JblTuneBeam2Verifier.SPEC_URL + "'>"),
                argumentSet("JBL ANC 인용이 기능 영역 밖", j, JBL_ANC, jbl, jbl.replace("<p>" + JblTuneBeam2Verifier.ANC_QUOTE + "</p>", "") + "<p>" + JblTuneBeam2Verifier.ANC_QUOTE + "</p>"),
                argumentSet("JBL Android 인용 일부", j, JBL_ANDROID, jbl, jbl.replace("Android 장치와 페어링할 수 있습니다.", "Android 장치와 페어링")),
                argumentSet("삼성 title 다른 색상", s, SAMSUNG_ANC, samsung, samsung.replace("(화이트)", "(블랙)")),
                argumentSet("삼성 canonical이 구매 URL", s, SAMSUNG_ANC, samsung, samsung.replace(SamsungBuds4Verifier.CANONICAL, SamsungBuds4Verifier.URL)),
                argumentSet("삼성 canonical 2개", s, SAMSUNG_BASIC, samsung, samsung + "<link rel='canonical' href='" + SamsungBuds4Verifier.CANONICAL + "'>"),
                argumentSet("삼성 ANC 인용과 제품 소개가 다른 문단", s, SAMSUNG_ANC, samsung, samsung.replace("사운드 시스템 ", "사운드 시스템</p><p>")),
                argumentSet("삼성 ANC 인용 일부", s, SAMSUNG_ANC, samsung, samsung.replace("차단하죠.", "차단")),
                argumentSet("삼성 기본 연결 인용 없음", s, SAMSUNG_BASIC, samsung, samsung.replace("OS에 관계없이", "갤럭시 기기에서만")));
    }

    @ParameterizedTest @MethodSource("rejectedPages")
    void changedRetailSpecificationPageIsNotConfirmed(BiPredicate<String, ProductFact> verifier, ProductFact fact, String page, String changed) {
        assertThat(changed).isNotEqualTo(page);
        assertThat(verifier.test(page, fact)).isTrue();
        assertThat(verifier.test(changed, fact)).isFalse();
    }

    @Test void sonyEachFactIsCheckedOnlyAgainstItsOwnSourcePageInTheBundle() {
        var both = bundle(SONY_SPEC, SONY_FIRMWARE);
        assertThat(SonyC710nVerifier.specification(both, SONY_ANC)).isTrue();
        assertThat(SonyC710nVerifier.specification(both, SONY_CONNECTION)).isTrue();
        assertThat(SonyC710nVerifier.specification(bundle(SONY_SPEC, null), SONY_CONNECTION)).isFalse();
        assertThat(SonyC710nVerifier.specification(bundle(null, SONY_FIRMWARE), SONY_ANC)).isFalse();
        // 두 페이지를 서로 바꿔 넣으면 canonical·title이 맞지 않는다.
        assertThat(SonyC710nVerifier.specification(bundle(SONY_FIRMWARE, SONY_SPEC), SONY_ANC)).isFalse();
        assertThat(SonyC710nVerifier.specification(bundle(SONY_FIRMWARE, SONY_SPEC), SONY_CONNECTION)).isFalse();
        // 펌웨어 버전이 바뀌면 자동 승인하지 않는다.
        var newer = SONY_FIRMWARE.replace("업데이트 1.0.5</h1>", "업데이트 1.0.6</h1>");
        assertThat(SonyC710nVerifier.specification(bundle(SONY_SPEC, newer), SONY_CONNECTION)).isFalse();
        var renamed = SONY_FIRMWARE.replace("버전 1.0.5 |", "버전 1.0.6 |");
        assertThat(SonyC710nVerifier.specification(bundle(SONY_SPEC, renamed), SONY_CONNECTION)).isFalse();
        var otherModel = SONY_FIRMWARE.replace("WF-C710N용", "WF-C700N용");
        assertThat(SonyC710nVerifier.specification(bundle(SONY_SPEC, otherModel), SONY_CONNECTION)).isFalse();
        var missingQuote = SONY_FIRMWARE.replace(SonyC710nVerifier.CONNECTION_QUOTE, "헤드셋을 연결합니다.");
        assertThat(SonyC710nVerifier.specification(bundle(SONY_SPEC, missingQuote), SONY_CONNECTION)).isFalse();
    }

    @Test void sonyMalformedOrOversizedBundleIsRejected() {
        for (var invalid : List.of("", "{", "[]", "\"" + SONY_SPEC + "\"", "{\"" + SonyC710nVerifier.SPEC_URL + "\":1}"))
            assertThat(SonyC710nVerifier.specification(invalid, SONY_ANC)).as(invalid).isFalse();
        var filler = "<!--" + "x".repeat(4_100_000) + "-->";
        assertThat(SonyC710nVerifier.specification(bundle(SONY_SPEC + filler, SONY_FIRMWARE), SONY_ANC)).isFalse();
    }
}
