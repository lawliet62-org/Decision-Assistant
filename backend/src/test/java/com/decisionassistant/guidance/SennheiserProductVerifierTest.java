package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import java.time.Instant;
import java.util.function.Consumer;
import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.assertThat;

class SennheiserProductVerifierTest {
    private static final String URL = "https://kr.sennheiser-hearing.com/product/detail.html?product_no=731";
    private static final String CANONICAL = "https://kr.sennheiser-hearing.com/product/모멘텀-트루-와이어리스-5/731/";
    private static String fixture() {
        var colors = new String[]{"블랙 그래파이트", "크림", "데님", "라벤더", "코퍼"};
        var variants = new java.util.ArrayList<String>();
        var options = new StringBuilder("<option value='*'>선택</option>");
        for (int i = 0; i < colors.length; i++) {
            var color = colors[i]; var code = "P0000BCD000" + (char)('B' + i);
            variants.add("""
                    {"@type":"Product","name":"모멘텀 트루 와이어리스 5 %s","color":"%s","sku":"cafe24_bnispace_1_731_%s",
                    "offers":{"@type":"Offer","price":429000,"priceCurrency":"KRW","availability":"https://schema.org/InStock","url":"%s?item_code=%s"}}
                    """.formatted(color, color, code, CANONICAL, code));
            options.append("<option value='").append(color).append("'>").append(color).append("</option>");
        }
        return "<link rel='canonical' href='" + CANONICAL + "'><script type='application/ld+json'>"
                + "{\"@type\":\"ProductGroup\",\"name\":\"모멘텀 트루 와이어리스 5\",\"productGroupID\":\"cafe24_bnispace_1_731\",\"variesBy\":[\"color\"],\"hasVariant\":["
                + String.join(",", variants) + "]}</script>"
                + "<div class='xans-product-detail'><span class='senn-final-price'>₩429,000</span>"
                + "<select product_type='product_option' option_product_no='731' option_title='컬러'>" + options + "</select>"
                + "<div class='productAction'><a class='btnSubmit gFull' href='#none'><span id='actionBuy'>바로 구매하기</span></a></div></div>";
    }
    private static OfficialProductParser.Result inspect(String html) {
        return OfficialProductParser.inspect(URL, new WebEvidenceProvider.Page("", "", html, URL), Instant.now(), true);
    }
    @Test void acceptsOnlyTheObservedEventNameWithMatchingCanonicalAndVariantUrls() {
        var event = fixture().replace("/product/모멘텀-", "/product/젠사페-모멘텀-")
                .replace("모멘텀 트루 와이어리스 5", "[젠사페] 모멘텀 트루 와이어리스 5");
        assertThat(inspect(event).product().offer().price()).isEqualByComparingTo("429000");
        assertThat(inspect(event.replace("/product/젠사페-", "/product/%EC%A0%A0%EC%82%AC%ED%8E%98-")).product()).isNotNull();
        for (var bad : java.util.List.of(
                event.replaceFirst("/product/젠사페-", "/product/"),
                event.replaceFirst("\\[젠사페\\] ", ""),
                event.replace("[젠사페]", "[다른 행사]"),
                event.replaceFirst("731/\\?item_code", "732/?item_code"),
                event.replaceFirst("731/\\?item_code", "731/?extra=1&item_code"),
                event.replaceFirst("429000", "399000"),
                event.replaceFirst("InStock", "OutOfStock"),
                event.replace("₩429,000", "₩399,000"))) assertThat(inspect(bad).product()).isNull();
        assertThat(OfficialStorePolicy.store(CANONICAL.replace("/product/", "/product/젠사페-"))).isPresent();
        assertThat(OfficialStorePolicy.store(CANONICAL.replace("/product/", "/product/임의행사-"))).isEmpty();
        assertThat(SennheiserProductVerifier.nameForCanonical(CANONICAL + "#other")).isEmpty();
        assertThat(OfficialProductParser.inspect(URL, new WebEvidenceProvider.Page("", "", event, URL), Instant.now()).product()).isNull();
    }
    @Test void rejectionLogsOnlyFixedStageAndCounts() {
        var html = fixture();
        try (var logs = new LogCapture(SennheiserProductVerifier.class)) {
            assertThat(SennheiserProductVerifier.price(html)).isPresent();
            assertThat(logs.messages()).isEmpty();
            // 직접 HTTP 응답처럼 판매처 script가 최종가를 아직 삽입하지 않은 경우
            assertThat(SennheiserProductVerifier.price(html.replace("<span class='senn-final-price'>₩429,000</span>", ""))).isEmpty();
            assertThat(SennheiserProductVerifier.price(html.replace("<span class='senn-final-price'>₩429,000</span>",
                    "<span class='senn-final-price'>₩429,000</span><span class='senn-final-price'>₩429,000</span>"))).isEmpty();
            assertThat(SennheiserProductVerifier.price(html.replace("₩429,000", "₩399,000"))).isEmpty();
            assertThat(SennheiserProductVerifier.price(html.replaceFirst("InStock", "OutOfStock"))).isEmpty();
            assertThat(SennheiserProductVerifier.price(html.replace("바로 구매하기", "품절"))).isEmpty();
            assertThat(logs.messages()).containsExactly(
                    "sennheiser_price_check product_no=731 stage=FINAL_PRICE_AREA finalPriceAreas=0",
                    "sennheiser_price_check product_no=731 stage=FINAL_PRICE_AREA finalPriceAreas=2",
                    "sennheiser_price_check product_no=731 stage=FINAL_PRICE_MISMATCH",
                    "sennheiser_price_check product_no=731 stage=VARIANT_OFFER",
                    "sennheiser_price_check product_no=731 stage=BUY_BUTTON buyButtons=1");
            assertThat(logs.messages()).allSatisfy(text -> assertThat(text).doesNotContain("429,000", "399,000", "크림", "<"));
        }
    }
    @Test void requiresSameModelColorOptionsStockAndUnconditionalPrice() {
        var html = fixture();
        assertThat(inspect(html).product().offer().price()).isEqualByComparingTo("429000");
        assertThat(inspect(html.replace("href='#none'", "href='" + URL + "#none'")).product()).isNotNull();
        for (var bad : java.util.List.of(
                html.replaceFirst("429000", "399000"), html.replace("₩429,000", "₩399,000"),
                html.replaceFirst("InStock", "OutOfStock"), html.replaceFirst("P0000BCD000B", "P0000BCD000Z"),
                html.replace("option_product_no='731'", "option_product_no='732'"),
                html.replace("value='크림'", "value='크림' disabled"),
                html.replace("class='btnSubmit gFull'", "class='btnSubmit gFull displaynone'"),
                html.replace("class='btnSubmit gFull'", "class='btnSubmit gFull' aria-disabled='true'"),
                html.replace("\"priceCurrency\":\"KRW\"", "\"priceCurrency\":\"KRW\",\"eligibleCustomerType\":\"member\""),
                html.replace("href='#none'", "href='https://untrusted.example/'"),
                html.replace(" href='#none'", ""),
                html.replace("바로 구매하기", "품절"), html.replace("productGroupID\":\"cafe24_bnispace_1_731", "productGroupID\":\"different"),
                html.replace("kr.sennheiser-hearing.com", "kr.sennheiser-hearing.com.evil.example"))) {
            assertThat(inspect(bad).product()).isNull();
        }
        assertThat(OfficialProductParser.inspect(URL, new WebEvidenceProvider.Page("", "", html, URL), Instant.now()).product()).isNull();
        assertThat(OfficialStorePolicy.store(URL.replace("731", "732"))).isEmpty();
        assertThat(OfficialStorePolicy.store(URL + "&extra=1")).isEmpty();
    }

    // 표 기반 거절 사례: 한 요소만 바꾸고 첫 거절 단계(sennheiser_price_check)까지 고정한다.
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
    private static void assertRejectedAt(String html, String stage) {
        try (var logs = new LogCapture(SennheiserProductVerifier.class)) {
            assertThat(SennheiserProductVerifier.price(html)).isEmpty();
            assertThat(logs.messages()).containsExactly("sennheiser_price_check product_no=731 stage=" + stage);
        }
    }
    static Stream<Arguments> rejectedPages() {
        var html = fixture(); var canonical = "<link rel='canonical' href='" + CANONICAL + "'>";
        var ld = html.substring(html.indexOf(LD), html.indexOf("</script>") + "</script>".length());
        var select = html.substring(html.indexOf("<select"), html.indexOf("</select>") + "</select>".length());
        var path = "/product/모멘텀-트루-와이어리스-5/731/";
        return Stream.of(
                Arguments.of("canonical 없음", html.replace(canonical, ""), "CANONICAL"),
                Arguments.of("canonical 2개", canonical + html, "CANONICAL"),
                Arguments.of("canonical이 http", html.replace("href='https://kr.sennheiser", "href='http://kr.sennheiser"), "CANONICAL_NAME"),
                Arguments.of("canonical이 다른 호스트", html.replace("href='https://kr.sennheiser-hearing.com", "href='https://www.sennheiser-hearing.com"), "CANONICAL_NAME"),
                Arguments.of("canonical에 query", html.replace(canonical, "<link rel='canonical' href='" + CANONICAL + "?coupon=1'>"), "CANONICAL_NAME"),
                Arguments.of("canonical에 port", html.replace(canonical, "<link rel='canonical' href='" + CANONICAL.replace(".com/", ".com:8443/") + "'>"), "CANONICAL_NAME"),
                Arguments.of("canonical이 확인하지 않은 행사 접두사", html.replace(canonical, "<link rel='canonical' href='" + CANONICAL.replace("/product/", "/product/블프-") + "'>"), "CANONICAL_NAME"),
                Arguments.of("canonical이 다른 상품 번호", html.replace(canonical, "<link rel='canonical' href='" + CANONICAL.replace("/731/", "/732/") + "'>"), "CANONICAL_NAME"),
                Arguments.of("JSON-LD 파싱 실패", html + LD + "{broken</script>", "JSON_LD_PARSE"),
                Arguments.of("ProductGroup 없음", html.replace("\"@type\":\"ProductGroup\"", "\"@type\":\"ItemPage\""), "PRODUCT_GROUP"),
                Arguments.of("ProductGroup 2개", html + ld, "PRODUCT_GROUP"),
                Arguments.of("일반 canonical에 행사 그룹명", group(html, g -> g.put("name", "[젠사페] 모멘텀 트루 와이어리스 5")), "PRODUCT_GROUP_IDENTITY"),
                Arguments.of("variesBy가 구성", group(html, g -> ((ArrayNode) g.get("variesBy")).set(0, "size")), "PRODUCT_GROUP_IDENTITY"),
                Arguments.of("variant 하나 누락", group(html, g -> ((ArrayNode) g.get("hasVariant")).remove(4)), "PRODUCT_GROUP_IDENTITY"),
                Arguments.of("등록되지 않은 색상", group(html, g -> variant(g, 0).put("color", "화이트")), "VARIANT_OFFER"),
                Arguments.of("같은 색상 variant 중복", group(html, g -> ((ArrayNode) g.get("hasVariant")).set(1, variant(g, 0).deepCopy())), "VARIANT_OFFER"),
                Arguments.of("variant 이름이 다른 모델", group(html, g -> variant(g, 0).put("name", "모멘텀 스포츠 블랙 그래파이트")), "VARIANT_OFFER"),
                Arguments.of("variant SKU가 다른 색상 코드", group(html, g -> variant(g, 0).put("sku", "cafe24_bnispace_1_731_P0000BCD000C")), "VARIANT_OFFER"),
                Arguments.of("예약 판매", group(html, g -> offer(g, 2).put("availability", "https://schema.org/PreOrder")), "VARIANT_OFFER"),
                Arguments.of("판매 종료", group(html, g -> offer(g, 2).put("availability", "https://schema.org/Discontinued")), "VARIANT_OFFER"),
                Arguments.of("KRW가 아닌 통화", group(html, g -> offer(g, 0).put("priceCurrency", "EUR")), "VARIANT_OFFER"),
                Arguments.of("조건부 priceSpecification", group(html, g -> offer(g, 0).putObject("priceSpecification").put("price", 399000)), "VARIANT_OFFER"),
                Arguments.of("회원 대상 eligibleCustomerType", group(html, g -> offer(g, 0).put("eligibleCustomerType", "Member")), "VARIANT_OFFER"),
                Arguments.of("묶음 수량 eligibleQuantity", group(html, g -> offer(g, 0).putObject("eligibleQuantity").put("minValue", 2)), "VARIANT_OFFER"),
                Arguments.of("회원 등급 validForMemberTier", group(html, g -> offer(g, 0).put("validForMemberTier", "VIP")), "VARIANT_OFFER"),
                Arguments.of("대여 businessFunction", group(html, g -> offer(g, 0).put("businessFunction", "LeaseOut")), "VARIANT_OFFER"),
                Arguments.of("할인 기간 priceValidUntil", group(html, g -> offer(g, 0).put("priceValidUntil", "2030-12-31")), "VARIANT_OFFER"),
                Arguments.of("중고 상품", group(html, g -> offer(g, 0).put("itemCondition", "https://schema.org/UsedCondition")), "VARIANT_OFFER"),
                Arguments.of("Offer URL이 http", group(html, g -> offer(g, 0).put("url", CANONICAL.replace("https:", "http:") + "?item_code=P0000BCD000B")), "VARIANT_OFFER"),
                Arguments.of("Offer URL에 port", group(html, g -> offer(g, 0).put("url", CANONICAL.replace(".com/", ".com:8443/") + "?item_code=P0000BCD000B")), "VARIANT_OFFER"),
                Arguments.of("Offer URL에 fragment", group(html, g -> offer(g, 0).put("url", CANONICAL + "?item_code=P0000BCD000B#member")), "VARIANT_OFFER"),
                Arguments.of("Offer URL이 다른 색상 코드", group(html, g -> offer(g, 0).put("url", CANONICAL + "?item_code=P0000BCD000C")), "VARIANT_OFFER"),
                Arguments.of("Offer URL이 행사 경로", group(html, g -> offer(g, 0).put("url", CANONICAL.replace("/product/", "/product/젠사페-") + "?item_code=P0000BCD000B")), "VARIANT_OFFER"),
                Arguments.of("가격 0", group(html, allOffers(o -> o.put("price", 0))), "OFFER_PRICE_FORMAT"),
                Arguments.of("가격 소수", group(html, allOffers(o -> o.put("price", 429000.5))), "OFFER_PRICE_FORMAT"),
                Arguments.of("가격 9자리", group(html, allOffers(o -> o.put("price", 100_000_000))), "OFFER_PRICE_FORMAT"),
                Arguments.of("색상별 가격이 다름", group(html, g -> offer(g, 4).put("price", 399000)), "OFFER_PRICE_AMBIGUOUS"),
                Arguments.of("상세 영역 없음", html.replace("xans-product-detail", "xans-product-related"), "DETAIL_ROOT detailRoots=0"),
                Arguments.of("상세 영역 2개", html + "<div class='xans-product-detail'></div>", "DETAIL_ROOT detailRoots=2"),
                Arguments.of("옵션 select 없음", html.replace(select, ""), "OPTION_SELECT"),
                Arguments.of("구매 옵션 select 추가", html.replace(select, select + "<select product_type='product_option' option_product_no='731' option_title='구성'></select>"), "OPTION_SELECT"),
                Arguments.of("옵션 제목이 구성", html.replace("option_title='컬러'", "option_title='구성'"), "OPTION_SELECT"),
                Arguments.of("옵션 하나 누락", html.replace("<option value='코퍼'>코퍼</option>", ""), "OPTION_SET"),
                Arguments.of("등록되지 않은 옵션 추가", html.replace("</select>", "<option value='화이트'>화이트</option></select>"), "OPTION_SET"),
                Arguments.of("최종가 원 단위 표기", html.replace("₩429,000", "429,000원"), "FINAL_PRICE_AREA finalPriceAreas=1"),
                Arguments.of("최종가 통화 기호가 다름", html.replace("₩429,000", "$429,000"), "FINAL_PRICE_AREA finalPriceAreas=1"),
                Arguments.of("최종가 숫자 없음", html.replace("₩429,000", "₩,"), "FINAL_PRICE_AREA finalPriceAreas=1"),
                Arguments.of("최종가에 조건 문구", html.replace("₩429,000", "₩399,000 쿠폰가"), "FINAL_PRICE_AREA finalPriceAreas=1"),
                Arguments.of("구매 버튼 없음", html.replace("id='actionBuy'", "id='actionCart'"), "BUY_BUTTON buyButtons=0"),
                Arguments.of("구매 버튼 2개", html.replace("</a></div></div>", "</a><a class='btnSubmit gFull' href='#none'><span id='actionBuy'>바로 구매하기</span></a></div></div>"), "BUY_BUTTON buyButtons=2"),
                Arguments.of("구매 버튼 문구가 품절", html.replace("바로 구매하기", "품절"), "BUY_BUTTON buyButtons=1"),
                Arguments.of("구매 링크가 gFull 아님", html.replace("class='btnSubmit gFull'", "class='btnSubmit'"), "BUY_LINK"),
                Arguments.of("구매 링크가 외부 주소", html.replace("href='#none'", "href='https://untrusted.example/#none'"), "BUY_LINK"),
                Arguments.of("구매 버튼 displaynone", html.replace("class='btnSubmit gFull'", "class='btnSubmit gFull displaynone'"), "BUY_BUTTON_HIDDEN_OR_DISABLED"),
                Arguments.of("구매 버튼 aria-disabled", html.replace("class='btnSubmit gFull'", "class='btnSubmit gFull' aria-disabled='true'"), "BUY_BUTTON_HIDDEN_OR_DISABLED"),
                Arguments.of("구매 버튼 aria-hidden", html.replace("<span id='actionBuy'", "<span aria-hidden='true' id='actionBuy'"), "BUY_BUTTON_HIDDEN_OR_DISABLED"),
                Arguments.of("구매 영역 visibility hidden", html.replace("<div class='productAction'>", "<div class='productAction' style='visibility: hidden'>"), "BUY_BUTTON_HIDDEN_OR_DISABLED"));
    }
    @ParameterizedTest(name = "{0}") @MethodSource("rejectedPages")
    void rejectsEachUnconfirmedPurchaseConditionAtItsStage(String name, String html, String stage) {
        assertThat(SennheiserProductVerifier.price(fixture())).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("429000"));
        assertRejectedAt(html, stage);
    }
    @Test void missingOrOversizedInputIsRejectedBeforeParsing() {
        assertRejectedAt(null, "HTML_SIZE");
        assertRejectedAt(fixture() + " ".repeat(2_000_000), "HTML_SIZE");
        assertRejectedAt("", "CANONICAL");
    }
    @Test void canonicalNameAcceptsOnlyTheTwoObservedForms() {
        assertThat(SennheiserProductVerifier.nameForCanonical(CANONICAL)).contains("모멘텀 트루 와이어리스 5");
        assertThat(SennheiserProductVerifier.nameForCanonical(CANONICAL.replace("/product/", "/product/젠사페-"))).contains("[젠사페] 모멘텀 트루 와이어리스 5");
        for (var bad : java.util.List.of("not a url", "https://user@kr.sennheiser-hearing.com/product/모멘텀-트루-와이어리스-5/731/",
                CANONICAL.replace("/731/", "/731"), CANONICAL.replace("모멘텀", "모멘텀-스포츠")))
            assertThat(SennheiserProductVerifier.nameForCanonical(bad)).isEmpty();
    }
}
