package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.function.Predicate;
import java.util.function.UnaryOperator;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.params.provider.Arguments.argumentSet;

/**
 * QCY·Apple·Marshall·젠하이저·Bose·리버티 5·오디오테크니카 사양 verifier의 거절 사례.
 * 매 사례에서 기준 페이지가 통과하는지, 변형이 실제로 페이지를 바꿨는지 함께 확인해 다른 이유로 거절되는 경우를 배제한다.
 */
class SpecificationVerifierRejectionsTest {
    private static Arguments reject(String label, Predicate<String> verifier, String page, UnaryOperator<String> change) {
        return argumentSet(label, verifier, page, change);
    }
    private static UnaryOperator<String> replace(String from, String to) {
        return page -> {
            assertThat(page).contains(from);
            return page.replace(from, to);
        };
    }
    private static UnaryOperator<String> append(String fragment) { return page -> page + fragment; }

    static Stream<Arguments> qcy() {
        var store = SpecificationPages.qcyStore("990", SpecificationPages.HT16_NAME);
        Predicate<String> ht16 = QcySpecificationVerifier::matchesHt16Anc;
        var t13 = SpecificationPages.T13_PRO;
        Predicate<String> water = h -> QcySpecificationVerifier.matches(h, "QCY T13 Pro", "Water Resistance Range", "IPX4");
        Predicate<String> compatibility = h -> QcySpecificationVerifier.matches(h, "QCY T13 Pro", "Compatible Systems", "iOS / Android");
        Predicate<String> anc = QcySpecificationVerifier::matchesAnc;
        var ht08 = SpecificationPages.HT08;
        Predicate<String> article = QcySpecificationVerifier::matchesHt08Anc;
        var ht19 = SpecificationPages.HT19;
        Predicate<String> ht19Anc = QcySpecificationVerifier::matchesHt19ModelAndAnc;
        return Stream.of(
                reject("매장 title 접미사 다름", ht16, store, replace(" - QCY스토어</title>", " - QCY Store</title>")),
                reject("매장 canonical 2개", ht16, store, append("<link rel='canonical' href='https://qcystore.co.kr/product/model/990/'>")),
                reject("매장 canonical 다른 판매처", ht16, store, replace("https://qcystore.co.kr/product/model/990/", "https://example.com/product/model/990/")),
                reject("매장 h1과 title 이름 다름", ht16, store, replace("블랙</h1>", "화이트</h1>")),
                reject("매장 ProductGroup 2개", ht16, store, x -> x + x.substring(x.indexOf("<script"))),
                reject("매장 ProductGroup 없음", ht16, store, replace("ProductGroup", "Product")),
                reject("매장 구조화 데이터 JSON 오류", ht16, store, append("<script type='application/ld+json'>{broken</script>")),
                reject("T13 Pro 방수 값에 조건 추가", water, t13, replace("IPX4", "IPX4 (earbuds only)")),
                reject("T13 Pro 방수 항목 없음", water, t13, replace("<br>Water Resistance Range: IPX4", "")),
                reject("T13 Pro 방수 단위 표기 다름", water, t13, replace("IPX4", "IP X4")),
                reject("T13 Pro 모델 사양표 2개", water, t13, append(SpecificationPages.qcySpecs("QCY T13 Pro", "Water Resistance Range: IPX4"))),
                reject("T13 Pro 호환성 값 일부", compatibility, t13, replace("iOS / Android", "Android")),
                reject("T13 Pro 호환성 라벨 다름", compatibility, t13, replace("Compatible Systems:", "Compatible App:")),
                reject("T13 Pro ANC title 다른 모델", anc, t13, replace("<title>QCY T13 Pro ", "<title>QCY T13 ANC ")),
                reject("T13 Pro ANC 설명 dB 다름", anc, t13, replace("50dB Adaptive ANC", "40dB Adaptive ANC")),
                reject("T13 Pro ANC 설명에 미지원", anc, t13, replace("Up to 47H", "ANC unsupported in this region, up to 47H")),
                reject("T13 Pro ANC 사양표 없음", anc, t13, replace("Product Name: QCY T13 Pro", "Product Name: QCY T13")),
                reject("HT19 title 다른 모델", ht19Anc, ht19, replace("MeloBuds N60:", "MeloBuds N70:")),
                reject("HT19 subtitle dB만 있음", ht19Anc, ht19, replace("56dB ANC, ", "56dB, ")),
                reject("HT19 사양표 모델 다름", ht19Anc, ht19, replace("Product Name: QCY MeloBuds N60", "Product Name: QCY MeloBuds Pro")),
                reject("HT08 게시글 번호 없음", article, ht08, replace("value='16170'", "value='16171'")),
                reject("HT08 게시글 2개", article, ht08, replace("</form>", "</form><div id='gd' class='xans-board-read'></div>")),
                reject("HT08 본문 2개", article, ht08, replace("</div></div></div></form>", "</div><div class='fr-view-article'>다른 글</div></div></div></form>")),
                reject("HT08 제목 다른 모델", article, ht08, replace("<h2>QCY, 적응형", "<h2>QCY, 일반")));
    }

    static Stream<Arguments> apple() {
        var pro = SpecificationPages.APPLE_PRO3;
        var five = SpecificationPages.APPLE_5;
        Predicate<String> anc = h -> AppleSpecificationVerifier.matches(h, "ANC 지원");
        Predicate<String> water = h -> AppleSpecificationVerifier.matches(h, "방수");
        Predicate<String> ios = h -> AppleSpecificationVerifier.matches(h, "호환성");
        Predicate<String> water5 = h -> AppleSpecificationVerifier.matchesAirpods5(h, "방수");
        return Stream.of(
                reject("ANC 이전 세대 title", anc, pro, replace("AirPods Pro 3 - ", "AirPods Pro 2 - ")),
                reject("ANC 항목에 조건 추가", anc, pro, replace("<li>액티브 노이즈 캔슬링</li>", "<li>액티브 노이즈 캔슬링(일부 모델)</li>")),
                reject("ANC 항목이 다른 영역에만 있음", anc, pro, replace("section-audio", "section-other")),
                reject("방수 항목 추가", water, pro, replace("충전 케이스</li>", "충전 케이스</li><li>IPX4</li>")),
                reject("방수 등급 표기 다름", water, pro, replace("(IP57)", "(IPX7)")),
                reject("Pro 3 방수 문구를 AirPods 5 verifier로", water5, five, replace("(IP57)</li>", "(IP57): AirPods&nbsp;Pro&nbsp;및 충전 케이스</li>")),
                reject("AirPods 5 방수에 Pro 3 title", water5, five, replace("<title>AirPods 5 - ", "<title>AirPods Pro 3 - ")),
                reject("호환성 iOS 항목 2개", ios, pro, replace("<li>iPad 모델</li>", "<li>iPad 모델</li><li>iOS 17 이상</li>")),
                reject("호환성 iOS 문구 중복", ios, pro, replace("<li>iPad 모델</li>", "<li>" + AppleSpecificationVerifier.IOS_QUOTE + "</li>")),
                reject("호환성 기본 오디오 문구 없음", ios, pro, replace(AppleSpecificationVerifier.BASIC_AUDIO, "기타 기기")),
                reject("호환성 title 2개", ios, pro, append("<title>AirPods Pro 3 - 제품 사양 - Apple (KR)</title>")),
                reject("호환성 canonical 다른 지역", ios, pro, replace("apple.com/kr/airpods-pro", "apple.com/jp/airpods-pro")),
                reject("호환성 canonical 2개", ios, pro, append("<link rel='canonical' href='https://www.apple.com/kr/airpods-pro/specs/'>")));
    }

    static Stream<Arguments> marshall() {
        var m = SpecificationPages.MOTIF;
        Predicate<String> motif = MarshallSpecificationVerifier::matches;
        var minor = SpecificationPages.MINOR_IV;
        Predicate<String> water = MarshallSpecificationVerifier::matchesMinorIvWater;
        return Stream.of(
                reject("MOTIF 구조화 Product 2개", motif, m, x -> x + x.substring(x.indexOf("<script"), x.indexOf("</script>") + 9)),
                reject("MOTIF 구조화 Product 없음", motif, m, replace("\"@type\":\"Product\"", "\"@type\":\"Thing\"")),
                reject("MOTIF 구조화 데이터 JSON 오류", motif, m, append("<script type='application/ld+json'>{broken</script>")),
                reject("MOTIF 구조화 이름 다름", motif, m, replace("\"name\":\"MOTIF II A.N.C.\"", "\"name\":\"MOTIF A.N.C.\"")),
                reject("MOTIF canonical 다른 pid", motif, m, replace("href='" + SpecificationPages.MOTIF_URL, "href='" + SpecificationPages.MOTIF_URL.replace("1006450", "1006451"))),
                reject("MOTIF canonical 다른 지역", motif, m, replace("href='https://www.marshall.com/kr/ko/", "href='https://www.marshall.com/us/en/")),
                reject("MOTIF h1 2개", motif, m, append("<h1>MOTIF II A.N.C.</h1>")),
                reject("MOTIF ANC 값에 조건", motif, m, replace("<p>예</p>", "<p>예(이어버드만)</p>")),
                reject("MOTIF ANC 라벨 표기 다름", motif, m, replace("<p>액티브 노이즈 캔슬링</p>", "<p>노이즈 캔슬링</p>")),
                reject("MINOR IV 행에 값 2개", water, minor, replace("<div>이어버드 IPX4</div>", "<div>이어버드 IPX4</div><div>케이스 없음</div>")),
                reject("MINOR IV 라벨이 행의 첫 칸 아님", water, minor, replace("<div><div>방수</div><div>이어버드 IPX4</div></div>", "<div><div>이어버드 IPX4</div><div>방수</div></div>")),
                reject("MINOR IV 값에 케이스 포함", water, minor, replace("이어버드 IPX4", "이어버드 및 케이스 IPX4")),
                reject("MINOR IV 구조화 url 다른 판매처", water, minor, replace("\"url\":\"https://www.marshall.com", "\"url\":\"https://untrusted.example")),
                reject("MINOR IV canonical 다른 pid", water, minor, replace("href='" + SpecificationPages.MINOR_IV_URL, "href='" + SpecificationPages.MINOR_IV_URL.replace("1006653", "1006650"))),
                reject("MINOR IV h1 다른 모델", water, minor, replace("<h1>MINOR IV</h1>", "<h1>MINOR III</h1>")));
    }

    static Stream<Arguments> sennheiser() {
        var s = SpecificationPages.SENNHEISER;
        Predicate<String> anc = h -> SennheiserSpecificationVerifier.matches(h, "ANC 지원");
        Predicate<String> water = h -> SennheiserSpecificationVerifier.matches(h, "방수");
        return Stream.of(
                reject("사양표 2개", water, s, append("<div class='table-wrapper'></div>")),
                reject("방수 설명 2개", water, s, replace("(이어버드만 해당)</div>", "(이어버드만 해당)</div><div class='description'>케이스 미지원</div>")),
                reject("방수 범위가 케이스 포함으로 바뀜", water, s, replace("(이어버드만 해당)", "(이어버드 및 케이스)")),
                reject("ANC 라벨 표기 다름", anc, s, replace(">액티브 노이즈 캔슬링<", ">액티브 노이즈 캔슬링 기능<")),
                reject("ANC 설명에 조건", anc, s, replace("하이브리드 적응형 ANC", "하이브리드 적응형 ANC(앱 설정 시)")),
                reject("ProductGroup 없음", anc, s, replace("ProductGroup", "Product")),
                reject("구조화 데이터 JSON 오류", anc, s, append("<script type='application/ld+json'>{broken</script>")),
                reject("h1 2개", anc, s, append("<h1>모멘텀 트루 와이어리스 5</h1>")),
                reject("canonical 다른 판매처", anc, s, replace("https://kr.sennheiser-hearing.com/product/", "https://example.com/product/")),
                reject("canonical 2개", anc, s, append("<link rel='canonical' href='https://kr.sennheiser-hearing.com/product/모멘텀-트루-와이어리스-5/731/'>")));
    }

    static Stream<Arguments> bose() {
        var b = BoseQcSpecificationTest.HTML;
        Predicate<String> anc = BoseQcSpecificationRefreshWorker::matches;
        var card = b.substring(b.indexOf("<li class='product-carousel__item'>"), b.indexOf("</li>") + 5);
        return Stream.of(
                reject("비교 카드 2개", anc, b, append(card)),
                reject("ANC 값 class 다름", anc, b, replace("class='product-attribute-value'", "class='product-attribute-note'")),
                reject("ANC 라벨 뒤 값 없음", anc, b, replace("<p class='product-attribute-value'>Yes</p>", "")),
                reject("ANC 값에 조건", anc, b, replace(">Yes</p>", ">Yes (app)</p>")),
                reject("ANC 라벨 2개", anc, b, replace("</li>", "<p class='product-attribute-name'>Active Noise Cancellation</p><p class='product-attribute-value'>Yes</p></li>")),
                reject("canonical 2개", anc, b, append("<link rel='canonical' href='" + BoseQcSpecificationSource.URL + "'>")),
                reject("canonical 다른 지역", anc, b, replace("https://www.bose.com/p/", "https://www.bose.co.uk/p/")),
                reject("색상 input 없음", anc, b, replace("id='iceblue-qcearb24-headphonein-ddpmnt-ww'", "id='black-qcearb24-headphonein-ddpmnt-ww'")),
                reject("제품명 2개", anc, b, append("<h1 class='product-name'>Bose QuietComfort Earbuds</h1>")));
    }

    static Stream<Arguments> liberty() {
        var l = SpecificationPages.LIBERTY;
        Predicate<String> anc = AnkerLibertySpecificationVerifier::matches;
        Predicate<String> multipoint = AnkerLibertySpecificationVerifier::matchesMultipoint;
        return Stream.of(
                reject("허용 목록 밖의 title", anc, l, replace("with Dolby 3D Audio</title>", "with Dolby Atmos</title>")),
                reject("h1 다른 모델", anc, l, replace("<h1>soundcore Liberty 5 |", "<h1>soundcore Liberty 5 Pro |")),
                reject("description 시작 문구 다름", anc, l, replace("content=\"Buy soundcore Liberty 5", "content=\"Shop soundcore Liberty 5")),
                reject("ANC 굵은 문구에 콜론 없음", anc, l, replace("ANC 3.0:</strong>", "ANC 3.0</strong>")),
                reject("ANC 굵은 문구 버전 다름", anc, l, replace("ANC 3.0:", "ANC 2.0:")),
                reject("ANC 문구가 굵은 글씨 아님", anc, l, replace("<strong>Real-Time Adaptive ANC 3.0:</strong>", "<span>Real-Time Adaptive ANC 3.0:</span>")),
                reject("Specs 제목이 h3", multipoint, l, replace("<h2>Specs</h2>", "<h3>Specs</h3>")),
                reject("Specs 제목이 표 바로 앞이 아님", multipoint, l, replace("<h2>Specs</h2>", "<h2>Specs</h2><p>All models</p>")),
                reject("멀티포인트 행 셀이 th", multipoint, l, replace("<td>Multipoint Connection</td>", "<th>Multipoint Connection</th>")),
                reject("멀티포인트 행 셀 3개", multipoint, l, replace("<td>Yes</td>", "<td>Yes</td><td>2 devices</td>")),
                reject("멀티포인트 값 소문자", multipoint, l, replace(">Yes<", ">yes<")),
                reject("canonical 다른 모델", multipoint, l, replace("a3957-liberty-5", "a3954-liberty-4")));
    }

    static Stream<Arguments> audioTechnica() {
        var sq1 = SpecificationPages.AUDIO_TECHNICA_SQ1;
        Predicate<String> anc = AudioTechnicaSpecificationRefreshWorker::matches;
        var ac5 = SpecificationPages.AUDIO_TECHNICA_AC5;
        Predicate<String> form = AudioTechnicaAc5SpecificationRefreshWorker::matches;
        return Stream.of(
                reject("SQ1 title 다른 모델", anc, sq1, replace("『ATH-SQ1TW2NC』", "『ATH-SQ1TW2』")),
                reject("SQ1 title 2개", anc, sq1, append("<title>other</title>")),
                reject("SQ1 ANC 굵은 문구 없음", anc, sq1, replace("class='style_bold'", "class='style_plain'")),
                reject("SQ1 ANC 굵은 문구 2개", anc, sq1, append("<span class='style_bold'>" + AudioTechnicaSpecificationRefreshWorker.QUOTE + "</span>")),
                reject("SQ1 ANC 굵은 문구에 다른 글자", anc, sq1, replace("機能を新搭載", "機能は非搭載")),
                reject("SQ1 ANC 문구 앞에 조건", anc, sq1, replace("'>アクティブ", "'>一部モデルにアクティブ")),
                reject("AC5 canonical 다른 상품", form, ac5, replace("href='https://audio-technica.co.kr/product/ath-ac5tw/921/'", "href='https://audio-technica.co.kr/product/ath-ac5tw/955/'")),
                reject("AC5 canonical 2개", form, ac5, append("<link rel='canonical' href='" + AudioTechnicaProductVerifier.AC5_URL + "'>")),
                reject("AC5 상세 영역 2개", form, ac5, append("<div class='xans-product-detail'></div>")),
                reject("AC5 상세 영역 없음", form, ac5, replace("xans-product-detail", "related-product")),
                reject("AC5 제품명 다름", form, ac5, replace("<h2>ATH-AC5TW</h2>", "<h2>ATH-CKS50TW2</h2>")),
                reject("AC5 설명 문단 2개", form, ac5, replace("이어폰</p>", "이어폰</p><p>추가 설명</p>")),
                reject("AC5 형태 문구 다름", form, ac5, replace("무선 오픈이어 이어폰", "무선 이어폰")),
                reject("AC5 ProductGroup ID 다름", form, ac5, replace("cafe24_audiotechnica_1_921", "cafe24_audiotechnica_1_955")),
                reject("AC5 ProductGroup 이름 다름", form, ac5, replace("\"name\":\"ATH-AC5TW\"", "\"name\":\"ATH-AC5\"")),
                reject("AC5 ProductGroup 없음", form, ac5, replace("ProductGroup", "Product")),
                reject("AC5 구조화 데이터 JSON 오류", form, ac5, append("<script type='application/ld+json'>{broken</script>")));
    }

    static Stream<Arguments> rejected() {
        return Stream.of(qcy(), apple(), marshall(), sennheiser(), bose(), liberty(), audioTechnica()).flatMap(s -> s);
    }

    @ParameterizedTest @MethodSource("rejected")
    void changedModelOrSpecificationAreaIsNotConfirmed(Predicate<String> verifier, String page, UnaryOperator<String> change) {
        var changed = change.apply(page);
        assertThat(changed).as("변형").isNotEqualTo(page);
        assertThat(verifier.test(page)).as("기준 페이지").isTrue();
        assertThat(verifier.test(changed)).isFalse();
    }

    @Test
    void unsupportedSpecificationNameIsNotConfirmedOnAnOtherwiseValidPage() {
        var pro = SpecificationPages.APPLE_PRO3;
        assertThat(AppleSpecificationVerifier.matches(pro, "ANC 지원")).as("기준 페이지").isTrue();
        assertThat(AppleSpecificationVerifier.matches(pro, "형태")).isFalse();
    }
}
