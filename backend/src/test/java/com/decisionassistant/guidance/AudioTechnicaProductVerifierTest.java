package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.*;

class AudioTechnicaProductVerifierTest {
    private static String fixture() {
        var colors = List.of("블랙", "그레이", "포레스트그린", "카페라테");
        var variants = new ArrayList<String>(); var options = new StringBuilder("<option value='*'>선택</option>");
        for (int i = 0; i < colors.size(); i++) {
            var color = colors.get(i); var code = "P0000BKT000" + (char) ('A' + i);
            variants.add("""
                {"@type":"Product","name":"ATH-SQ1TW2NC %s","color":"%s","sku":"cafe24_audiotechnica_1_955_%s",
                 "offers":{"@type":"Offer","price":139000,"priceCurrency":"KRW","availability":"https://schema.org/InStock",
                 "url":"https://www.audio-technica.kr/product/ath-sq1tw2nc/955/?item_code=%s"}}
                """.formatted(color, color, code, code));
            options.append("<option value='").append(color).append("'>").append(color).append("</option>");
        }
        return "<link rel='canonical' href='" + AudioTechnicaProductVerifier.URL + "'><script type='application/ld+json'>"
                + "{\"@type\":\"ProductGroup\",\"@id\":\"https://www.audio-technica.kr/product/ath-sq1tw2nc/955/\",\"name\":\"ATH-SQ1TW2NC\",\"productGroupID\":\"cafe24_audiotechnica_1_955\",\"variesBy\":[\"color\"],\"hasVariant\":["
                + String.join(",", variants) + "]}</script>"
                + "<div class='xans-product-detail'><div class='detail_name'><p>노이즈캔슬링 소형 초경량 디자인</p><h2>ATH-SQ1TW2NC</h2></div>"
                + "<div class='detail_price'><span class='product_price'>139,000원</span><span class='product_sale_price'></span></div>"
                + "<select product_type='product_option' option_title='색상'>" + options + "</select>"
                + "<div class='xans-product-action'><a class='btnSubmit' href='#none'><span id='actionBuy'>바로구매</span></a></div></div>";
    }
    private static OfficialProductParser.Result inspect(String html) {
        var url = AudioTechnicaProductVerifier.URL;
        return OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", html, url), Instant.now(), true);
    }
    private static String ac5Fixture() {
        var colors = List.of("블랙", "리치 화이트"); var variants = new ArrayList<String>(); var options = new StringBuilder("<option value='*'>선택</option>");
        for (int i = 0; i < colors.size(); i++) {
            var color = colors.get(i); var code = "P0000BJL000" + (char) ('A' + i);
            variants.add("""
                {"@type":"Product","name":"ATH-AC5TW %s","color":"%s","sku":"cafe24_audiotechnica_1_921_%s",
                 "offers":{"@type":"Offer","price":159000,"priceCurrency":"KRW","availability":"https://schema.org/InStock",
                 "url":"https://audio-technica.co.kr/product/ath-ac5tw/921/?item_code=%s"}}
                """.formatted(color, color, code, code));
            options.append("<option value='").append(color).append("'>").append(color).append("</option>");
        }
        return "<link rel='canonical' href='" + AudioTechnicaProductVerifier.AC5_URL + "'><script type='application/ld+json'>"
                + "{\"@type\":\"ProductGroup\",\"@id\":\"https://audio-technica.co.kr/product/ath-ac5tw/921/\",\"name\":\"ATH-AC5TW\",\"productGroupID\":\"cafe24_audiotechnica_1_921\",\"variesBy\":[\"color\"],\"hasVariant\":["
                + String.join(",", variants) + "]}</script><div class='xans-product-detail'><div class='detail_name'><p>무선 오픈이어 이어폰</p><h2>ATH-AC5TW</h2></div>"
                + "<div class='detail_price'><span class='product_price'>159,000원</span><span class='product_sale_price'></span></div>"
                + "<select product_type='product_option' option_title='색상'>" + options + "</select>"
                + "<div><a class='btnSubmit' href='#none'><span id='actionBuy'>바로구매</span></a></div></div>";
    }
    @Test void ac5RequiresOwnModelTwoColorsAndMatchingPurchasePrice() {
        var html = ac5Fixture(); var url = AudioTechnicaProductVerifier.AC5_URL;
        java.util.function.Function<String, OfficialProductParser.Result> inspect = value ->
                OfficialProductParser.inspect(url, new WebEvidenceProvider.Page("", "", value, url), Instant.now(), true);
        assertThat(inspect.apply(html).product().offer().price()).isEqualByComparingTo("159000");
        assertThat(AudioTechnicaAc5SpecificationRefreshWorker.matches(html)).isTrue();
        for (var bad : List.of(html.replaceFirst("159000", "129000"), html.replace("159,000원", "129,000원"),
                html.replaceFirst("InStock", "OutOfStock"), html.replaceFirst("P0000BJL000A", "P0000BJL000Z"),
                html.replace("value='리치 화이트'", "value='리치 화이트' disabled"), html.replace("class='btnSubmit'", "class='btnSubmit displaynone'"),
                html.replace("href='#none'", "href='https://untrusted.example/'"), html.replace("product_sale_price'></span>", "product_sale_price'>120,000원</span>")))
            assertThat(inspect.apply(bad).product()).isNull();
        assertThat(AudioTechnicaAc5SpecificationRefreshWorker.matches(html.replace("무선 오픈이어 이어폰", "일반 이어폰"))).isFalse();
        assertThat(inspect.apply(fixture()).product()).isNull();
    }
    @Test void onlyAcceptsSameModelStockOptionsAndUnconditionalDisplayedPrice() {
        var html = fixture();
        assertThat(inspect(html).product().offer().price()).isEqualByComparingTo("139000");
        var responsive = html.replace("<div class='xans-product-action'><a", "<div class='xans-product-action display_pc_only'><a")
                .replace("</a></div></div>", "</a></div><div class='xans-product-action gFixed'><a class='btnSubmit' href='#none'><span id='actionBuy'>바로구매</span></a></div></div>");
        assertThat(inspect(responsive).product()).isNotNull();
        assertThat(inspect(responsive.replace("gFixed", "other")).product()).isNull();
        assertThat(inspect(html.replace("https://www.audio-technica.kr/product/ath-sq1tw2nc/955/", AudioTechnicaProductVerifier.URL)).product()).isNotNull();
        assertThat(inspect(html.replaceFirst("https://www.audio-technica.kr/product/ath-sq1tw2nc/955/", AudioTechnicaProductVerifier.URL)).product()).isNull();
        for (var bad : List.of(html.replaceFirst("139000", "129000"), html.replace("139,000원", "129,000원"),
                html.replaceFirst("InStock", "OutOfStock"), html.replaceFirst("P0000BKT000A", "P0000BKT000Z"),
                html.replace("value='그레이'", "value='그레이' disabled"), html.replace("class='btnSubmit'", "class='btnSubmit displaynone'"),
                html.replace("class='btnSubmit'", "class='btnSubmit' aria-disabled='true'"), html.replace("href='#none'", "href='https://untrusted.example/'"),
                html.replace("product_sale_price'></span>", "product_sale_price'>110,000원</span>"),
                html.replace("\"priceCurrency\":\"KRW\"", "\"priceCurrency\":\"KRW\",\"eligibleCustomerType\":\"member\"")))
            assertThat(inspect(bad).product()).isNull();
        assertThat(OfficialStorePolicy.store(AudioTechnicaProductVerifier.URL + "?extra=1")).isEmpty();
    }
    @Test void specConfirmationRequiresExactModelAndDescription() {
        var html = "<title>完全ワイヤレスイヤホン『ATH-SQ1TW2NC』が登場｜オーディオテクニカ</title>"
                + "<span class='style_bold'>" + AudioTechnicaSpecificationRefreshWorker.QUOTE + "</span>";
        assertThat(AudioTechnicaSpecificationRefreshWorker.matches(html)).isTrue();
        assertThat(AudioTechnicaSpecificationRefreshWorker.matches(html.replace(AudioTechnicaSpecificationRefreshWorker.QUOTE, "通話用"))).isFalse();
        assertThat(AudioTechnicaSpecificationRefreshWorker.matches(html.replace("ATH-SQ1TW2NC", "ATH-SQ1TW2"))).isFalse();
        assertThat(AudioTechnicaSpecificationRefreshWorker.matches(html.replace("</title>", "</title><title>other</title>"))).isFalse();
        assertThat(AudioTechnicaSpecificationRefreshWorker.matches(html + "<span class='style_bold'>" + AudioTechnicaSpecificationRefreshWorker.QUOTE + "</span>")).isFalse();
    }

    // 표 기반 거절 사례: 이 verifier는 단계 로그가 없으므로 기준 fixture 통과와 한 요소만 바꾼 사본의 거절을 함께 확인한다.
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String LD = "<script type='application/ld+json'>";
    private static String group(String html, Consumer<ObjectNode> edit) {
        var start = html.indexOf(LD) + LD.length(); var end = html.indexOf("</script>", start);
        var node = (ObjectNode) JSON.readTree(html.substring(start, end)); edit.accept(node);
        return html.substring(0, start) + JSON.writeValueAsString(node) + html.substring(end);
    }
    private static ObjectNode variant(ObjectNode group, int index) { return (ObjectNode) group.get("hasVariant").get(index); }
    private static ObjectNode offer(ObjectNode group, int index) { return (ObjectNode) variant(group, index).get("offers"); }
    private static Consumer<ObjectNode> allOffers(Consumer<ObjectNode> edit) { return g -> g.get("hasVariant").forEach(v -> edit.accept((ObjectNode) v.get("offers"))); }
    static Stream<Arguments> rejectedPages() {
        var html = fixture(); var ld = html.substring(html.indexOf(LD), html.indexOf("</script>") + "</script>".length());
        var alias = "https://www.audio-technica.kr/product/ath-sq1tw2nc/955/";
        return Stream.of(
                Arguments.of("canonical 없음", html.replace("<link rel='canonical' href='" + AudioTechnicaProductVerifier.URL + "'>", "")),
                Arguments.of("canonical이 별칭 호스트", html.replace("<link rel='canonical' href='" + AudioTechnicaProductVerifier.URL, "<link rel='canonical' href='" + alias)),
                Arguments.of("canonical 2개", "<link rel='canonical' href='" + AudioTechnicaProductVerifier.URL + "'>" + html),
                Arguments.of("JSON-LD 파싱 실패", html + LD + "{broken</script>"),
                Arguments.of("ProductGroup 2개", html + ld),
                Arguments.of("그룹 @id가 다른 상품", group(html, g -> g.put("@id", "https://audio-technica.co.kr/product/ath-sq1tw2nc/956/"))),
                Arguments.of("그룹명이 다른 모델", group(html, g -> g.put("name", "ATH-SQ1TW2"))),
                Arguments.of("그룹 ID가 다른 상품", group(html, g -> g.put("productGroupID", "cafe24_audiotechnica_1_921"))),
                Arguments.of("variesBy에 구성 추가", group(html, g -> ((ArrayNode) g.get("variesBy")).add("size"))),
                Arguments.of("variant 하나 누락", group(html, g -> ((ArrayNode) g.get("hasVariant")).remove(3))),
                Arguments.of("같은 색상 variant 중복", group(html, g -> ((ArrayNode) g.get("hasVariant")).set(1, variant(g, 0).deepCopy()))),
                Arguments.of("variant 이름이 다른 모델", group(html, g -> variant(g, 0).put("name", "ATH-AC5TW 블랙"))),
                Arguments.of("variant SKU가 다른 색상", group(html, g -> variant(g, 0).put("sku", "cafe24_audiotechnica_1_955_P0000BKT000B"))),
                Arguments.of("예약 판매", group(html, g -> offer(g, 1).put("availability", "https://schema.org/PreOrder"))),
                Arguments.of("판매 종료", group(html, g -> offer(g, 1).put("availability", "https://schema.org/Discontinued"))),
                Arguments.of("KRW가 아닌 통화", group(html, g -> offer(g, 0).put("priceCurrency", "JPY"))),
                Arguments.of("할인 기간 priceValidUntil", group(html, g -> offer(g, 0).put("priceValidUntil", "2030-12-31"))),
                Arguments.of("조건부 priceSpecification", group(html, g -> offer(g, 0).putObject("priceSpecification").put("price", 99000))),
                Arguments.of("묶음 수량 eligibleQuantity", group(html, g -> offer(g, 0).putObject("eligibleQuantity").put("minValue", 2))),
                Arguments.of("회원 등급 validForMemberTier", group(html, g -> offer(g, 0).put("validForMemberTier", "VIP"))),
                Arguments.of("대여 businessFunction", group(html, g -> offer(g, 0).put("businessFunction", "LeaseOut"))),
                Arguments.of("중고 상품", group(html, g -> offer(g, 0).put("itemCondition", "https://schema.org/UsedCondition"))),
                Arguments.of("Offer URL이 다른 색상 코드", group(html, g -> offer(g, 0).put("url", alias + "?item_code=P0000BKT000B"))),
                Arguments.of("Offer URL에 추가 query", group(html, g -> offer(g, 0).put("url", alias + "?item_code=P0000BKT000A&coupon=1"))),
                Arguments.of("가격 0", group(html, allOffers(o -> o.put("price", 0)))),
                Arguments.of("가격 9자리", group(html, allOffers(o -> o.put("price", 100_000_000))).replace("139,000원", "100,000,000원")),
                Arguments.of("가격 소수", group(html, allOffers(o -> o.put("price", 139000.5)))),
                Arguments.of("상세 영역 2개", html + "<div class='xans-product-detail'></div>"),
                Arguments.of("상세 제목이 다른 모델", html.replace("<h2>ATH-SQ1TW2NC</h2>", "<h2>ATH-SQ1TW2</h2>")),
                Arguments.of("상세 제목 2개", html.replace("<h2>ATH-SQ1TW2NC</h2>", "<h2>ATH-SQ1TW2NC</h2></div><div class='detail_info'><h2>ATH-SQ1TW2NC</h2>")),
                Arguments.of("옵션 제목이 구성", html.replace("option_title='색상'", "option_title='구성'")),
                Arguments.of("옵션 select 2개", html.replace("</select>", "</select><select product_type='product_option' option_title='색상'></select>")),
                Arguments.of("등록되지 않은 옵션 추가", html.replace("</select>", "<option value='화이트'>화이트</option></select>")),
                Arguments.of("옵션 하나 누락", html.replace("<option value='카페라테'>카페라테</option>", "")),
                Arguments.of("표시가에 원 단위 없음", html.replace("139,000원", "139,000")),
                Arguments.of("표시가가 다른 통화", html.replace("139,000원", "₩139,000")),
                Arguments.of("표시가 영역 2개", html.replace("<span class='product_sale_price'>", "<span class='product_price'>139,000원</span><span class='product_sale_price'>")),
                Arguments.of("표시가 숫자 없음", html.replace("139,000원", ",원")),
                Arguments.of("구매 버튼 없음", html.replace("id='actionBuy'", "id='actionCart'")),
                Arguments.of("구매 버튼 3개", html.replace("</div></div>", "<a class='btnSubmit' href='#none'><span id='actionBuy'>바로구매</span></a><a class='btnSubmit' href='#none'><span id='actionBuy'>바로구매</span></a></div></div>")),
                Arguments.of("구매 버튼 품절", html.replace(">바로구매<", ">품절<")),
                Arguments.of("구매 링크 class 없음", html.replace("class='btnSubmit'", "class='btnCart'")),
                Arguments.of("구매 링크 숨김", html.replace("class='btnSubmit'", "class='btnSubmit' style='display: none'")));
    }
    @ParameterizedTest(name = "{0}") @MethodSource("rejectedPages")
    void rejectsEachUnconfirmedPurchaseCondition(String name, String html) {
        assertThat(AudioTechnicaProductVerifier.price(fixture())).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("139000"));
        assertThat(AudioTechnicaProductVerifier.price(html)).isEmpty();
    }
    @Test void missingOrOversizedInputIsRejected() {
        assertThat(AudioTechnicaProductVerifier.price(null)).isEmpty();
        assertThat(AudioTechnicaProductVerifier.ac5Price(null)).isEmpty();
        assertThat(AudioTechnicaProductVerifier.price("")).isEmpty();
        assertThat(AudioTechnicaProductVerifier.price(fixture() + " ".repeat(2_000_000))).isEmpty();
    }
    @Test void newConditionAndDisabledUnknownOptionDoNotChangeTheVerifiedPrice() {
        var html = group(fixture(), allOffers(o -> o.put("itemCondition", "https://schema.org/NewCondition")));
        assertThat(AudioTechnicaProductVerifier.price(html)).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("139000"));
        // 비활성 안내 항목(**, 구분선)은 구매 선택지가 아니므로 세지 않는다.
        assertThat(AudioTechnicaProductVerifier.price(fixture().replace("</select>", "<option value='**' disabled>---</option></select>")))
                .hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("139000"));
        assertThat(AudioTechnicaProductVerifier.ac5Price(ac5Fixture())).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("159000"));
        assertThat(AudioTechnicaProductVerifier.ac5Price(fixture())).isEmpty();
        assertThat(AudioTechnicaProductVerifier.price(ac5Fixture())).isEmpty();
    }
}
