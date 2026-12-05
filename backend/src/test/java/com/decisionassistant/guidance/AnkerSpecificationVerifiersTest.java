package com.decisionassistant.guidance;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.argumentSet;

/** 에어로클립·P31i·리버티 5 프로·P41i 사양 verifier: 기준 페이지는 통과하고 한 요소만 바꾼 사본은 거절한다. */
class AnkerSpecificationVerifiersTest {
    private static Arguments reject(String label, Predicate<String> verifier, String page, UnaryOperator<String> change) {
        return argumentSet(label, verifier, page, change);
    }
    private static UnaryOperator<String> replace(String from, String to) {
        return page -> {
            assertThat(page).contains(from);
            return page.replace(from, to);
        };
    }

    static Stream<Arguments> rejected() {
        Predicate<String> aero = AnkerAeroclipSpecificationVerifier::matches;
        var a = SpecificationPages.AEROCLIP;
        Predicate<String> p31i = AnkerP31iSpecificationVerifier::matches;
        var p = SpecificationPages.P31I;
        Predicate<String> water = AnkerLibertyProSpecificationVerifier::matches;
        Predicate<String> anc = AnkerLibertyProSpecificationVerifier::matchesAnc;
        var l = SpecificationPages.LIBERTY_PRO;
        Predicate<String> p41i = AnkerP41iVerifier::specification;
        var s = AnkerP41iVerifierTest.spec();
        return Stream.of(
                reject("에어로클립 canonical 다른 상품", aero, a, replace("/anker/45/", "/anker/46/")),
                reject("에어로클립 canonical 다른 판매처", aero, a, replace("ankerkorea.co.kr/product/anker", "example.com/product/anker")),
                reject("에어로클립 canonical 없음", aero, a, replace("rel='canonical'", "rel='alternate'")),
                reject("에어로클립 canonical 2개", aero, a, x -> x + "<link rel='canonical' href='https://ankerkorea.co.kr/product/anker/45/'>"),
                reject("에어로클립 h1 다른 모델", aero, a, replace("에어로클립 오픈형 블루투스이어폰 A3388</h1>", "에어로핏 프로 A3871</h1>")),
                reject("에어로클립 h1 2개", aero, a, x -> x + "<h1>추천 상품</h1>"),
                reject("에어로클립 title 다름", aero, a, replace("러닝 블루투스이어폰 A3388</title>", "블루투스이어폰</title>")),
                reject("에어로클립 그룹 이름 다름", aero, a, replace("A3388\",\"productGroupID", "A3389\",\"productGroupID")),
                reject("에어로클립 그룹 ID 다름", aero, a, replace("cafe24_ankerkr_1_45", "cafe24_ankerkr_1_46")),
                reject("에어로클립 그룹 없음", aero, a, replace("ProductGroup", "Product")),
                reject("에어로클립 그룹 2개", aero, a, x -> x + x.substring(x.indexOf("<script"))),
                reject("에어로클립 구조화 데이터 JSON 오류", aero, a, x -> x + "<script type='application/ld+json'>{broken</script>"),

                reject("P31i canonical 다른 모델", p31i, p, replace("/d1202'", "/d1203'")),
                reject("P31i canonical 다른 지역", p31i, p, replace("www.ankerjapan.com", "www.anker.com")),
                reject("P31i canonical 2개", p31i, p, x -> x + "<link rel='canonical' href='" + AnkerP31iSpecificationVerifier.URL + "'>"),
                reject("P31i h1 다른 모델", p31i, p, replace("<h1>Soundcore P31i</h1>", "<h1>Soundcore P40i</h1>")),
                reject("P31i title 다름", p31i, p, replace("<title>Soundcore P31i |", "<title>Soundcore P31 |")),
                reject("P31i description 2개", p31i, p, x -> x + "<meta name='description' content='other'>"),
                reject("P31i description 없음", p31i, p, replace("name='description'", "name='keywords'")),
                reject("P31i 설명이 ANC 문구로 시작하지 않음", p31i, p, replace("ストア。アクティブ", "ストア。新モデル。アクティブ")),
                reject("P31i 설명 ANC 문구 다름", p31i, p, replace("アクティブノイズキャンセリング搭載。", "ノイズキャンセリング非搭載。")),
                reject("P31i 설명 ANC 문구 뒤 마침표 없음", p31i, p, replace("搭載。最大", "搭載モデルは別売。最大")),

                reject("리버티 5 프로 canonical 다른 모델", water, l, replace("/d1203'", "/d1202'")),
                reject("리버티 5 프로 h1 다른 모델", water, l, replace("<h1>Soundcore Liberty 5 Pro</h1>", "<h1>Soundcore Liberty 5</h1>")),
                reject("리버티 5 프로 title 다름", water, l, replace("<title>Soundcore Liberty 5 Pro |", "<title>Soundcore Liberty 4 Pro |")),
                reject("리버티 5 프로 방수 제목 IP 다름", water, l, replace("<h3>IP55 防塵", "<h3>IP54 防塵")),
                reject("리버티 5 프로 방수 문단 IP 다름", water, l, replace("<p>IP55の", "<p>IP54の")),
                reject("리버티 5 프로 방수 문단 2개", water, l, replace("対応しています。</p>", "対応しています。</p><p>ケースは非対応</p>")),
                reject("리버티 5 프로 방수 영역 2개", water, l, x -> x + "<div class='pfs-text'><h3>IP55 防塵・防水規格</h3><p>IP55の防塵・防水規格に対応</p></div>"),
                reject("리버티 5 프로 방수 영역 class 다름", water, l, replace("<div class='pfs-text'><h3>IP55", "<div class='related'><h3>IP55")),
                reject("리버티 5 프로 ANC 제목 다름", anc, l, replace("Anker史上最高(※1)のノイズキャンセリング", "ノイズキャンセリング")),
                reject("리버티 5 프로 ANC 버전 다름", anc, l, replace("4.0を搭載。", "3.5を搭載。")),
                reject("리버티 5 프로 ANC 문장 끝 다름", anc, l, replace("4.0を搭載。", "4.0を搭載予定")),
                reject("리버티 5 프로 ANC 영역 2개", anc, l, x -> x + "<div class='pfs-text'><h3>Anker史上最高(※1)のノイズキャンセリング</h3>"
                        + "<p>究極の静けさを実現する、ウルトラノイズキャンセリング 4.0を搭載。</p></div>"),
                reject("리버티 5 프로 ANC canonical 다른 모델", anc, l, replace("/d1203'", "/d1202'")),

                reject("P41i canonical 다른 지역", p41i, s, replace("www.ankerjapan.com", "www.anker.com")),
                reject("P41i h1 2개", p41i, s, x -> x + "<h1>Soundcore P41i</h1>"),
                reject("P41i title 다름", p41i, s, replace("<title>Soundcore P41i |", "<title>Soundcore P40i |")),
                reject("P41i ANC 제목 버전 다름", p41i, s, replace("ウルトラノイズキャンセリング 2.0", "ウルトラノイズキャンセリング 3.0")),
                reject("P41i ANC 문구 뒤 'し、' 없음", p41i, s, replace("自動で調節し、", "自動で調節。")),
                reject("P41i ANC 문구 앞 다른 문장", p41i, s, replace("<p>" + AnkerP41iVerifier.QUOTE, "<p>オプションで" + AnkerP41iVerifier.QUOTE)),
                reject("P41i ANC 문단 2개", p41i, s, replace("集中できます。</p>", "集中できます。</p><p>別売</p>")),
                reject("P41i ANC 영역 2개", p41i, s, x -> x + x.substring(x.indexOf("<div class='pfs-text'>"))));
    }

    @ParameterizedTest @MethodSource("rejected")
    void onlyTheExactModelAndSpecificationAreaIsAccepted(Predicate<String> verifier, String page, UnaryOperator<String> change) {
        assertThat(verifier.test(page)).isTrue();
        var changed = change.apply(page);
        assertThat(changed).isNotEqualTo(page);
        assertThat(verifier.test(changed)).isFalse();
    }

    static Stream<Arguments> independent() {
        var l = SpecificationPages.LIBERTY_PRO;
        return Stream.of(
                argumentSet("방수 영역이 없어도 ANC는 확인", l.replace("<h3>IP55 防塵・防水規格</h3>", "<h3>防塵</h3>"), false, true),
                argumentSet("ANC 영역이 없어도 방수는 확인", l.replace("4.0を搭載。", "なし"), true, false));
    }

    @ParameterizedTest @MethodSource("independent")
    void libertyProWaterAndAncAreVerifiedIndependently(String page, boolean water, boolean anc) {
        assertThat(AnkerLibertyProSpecificationVerifier.matches(page)).isEqualTo(water);
        assertThat(AnkerLibertyProSpecificationVerifier.matchesAnc(page)).isEqualTo(anc);
    }
}
