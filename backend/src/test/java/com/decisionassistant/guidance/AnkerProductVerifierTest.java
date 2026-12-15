package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.util.*;
import java.util.function.Consumer;
import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.assertThat;

class AnkerProductVerifierTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String[] COLORS = {"블랙", "블루", "핑크", "화이트"};
    private static final String[] CODES = {"P00000BR000B", "P00000BR000C", "P00000BR000D", "P00000BR000E"};
    private static final Instant NOW = Instant.parse("2026-10-30T00:00:00Z");
    private static String page() { return page(0); }
    private static String page(boolean aero) { return page(aero ? 1 : 0); }
    private static String page(int type) {
        var variants = new ArrayList<Map<String, Object>>(); var stock = new LinkedHashMap<String, Object>();
        var options = new StringBuilder("<option value='*'>선택</option><option value='**' disabled>---</option>");
        var colors = type == 1 ? new String[]{"블랙", "화이트", "핑크", "블루"} : type == 2 ? new String[]{"블랙", "화이트"}
                : type == 3 ? new String[]{"미드나잇 블랙", "펄 화이트", "스카이 블루", "실버 핑크"} : COLORS;
        var codes = type == 1 ? new String[]{"P00000BT000B", "P00000BT000C", "P00000BT000D", "P00000BT000E"}
                : type == 2 ? new String[]{"P00000BO000B", "P00000BO000C"}
                : type == 3 ? new String[]{"P00000FY000A", "P00000FY000B", "P00000FY000C", "P00000FY000D"} : CODES;
        var number = type == 1 ? "45" : type == 2 ? "40" : type == 3 ? "154" : "43";
        var name = type == 1 ? AnkerProductVerifier.AERO_NAME : type == 2 ? AnkerProductVerifier.LIBERTY_NAME
                : type == 3 ? AnkerProductVerifier.PRO_NAME : AnkerProductVerifier.NAME;
        var dimension = type == 2 ? "옵션선택" : "색상선택";
        for (int i = 0; i < colors.length; i++) {
            var color = colors[i]; var code = codes[i];
            variants.add(Map.of("@type", "Product", "name", name + " " + color, "sku", "cafe24_ankerkr_1_" + number + "_" + code,
                    "additionalProperty", List.of(Map.of("@type", "PropertyValue", "name", dimension, "value", color)),
                    "offers", Map.of("@type", "Offer", "url", "https://ankerkorea.co.kr/product/anker/" + number + "/?item_code=" + code,
                            "price", 59990, "priceCurrency", "KRW", "availability", "https://schema.org/InStock", "priceValidUntil", "2030-12-31 00:00")));
            stock.put(code, Map.of("option_value", color, "is_selling", "T", "is_display", "T", "is_auto_soldout", "F", "is_reserve_stat", "N",
                    "option_price", 59990, "stock_price", "0.00", "origin_option_added_price", "0.00"));
            options.append("<option value='").append(color).append("'>").append(color).append("</option>");
        }
        var group = JSON.writeValueAsString(Map.of("@type", "ProductGroup", "name", name,
                "productGroupID", "cafe24_ankerkr_1_" + number, "variesBy", List.of(dimension), "hasVariant", variants));
        var stockString = JSON.writeValueAsString(stock).replace("\\", "\\\\").replace("\"", "\\\"");
        return "<link rel='canonical' href='https://ankerkorea.co.kr/product/anker/" + number + "/'>"
                + "<script type='application/ld+json'>" + group + "</script><script>var option_stock_data = '" + stockString + "';var product_sale_price = 39900;</script>"
                + "<div class='xans-product-detail'><table><tr><th>판매가</th><td><strong id='span_product_price_text'>59,990원</strong></td></tr>"
                + "<tr><th>할인가</th><td><span id='span_optimum_discount_price'>39,900원</span></td></tr></table>"
                + "<select product_type='product_option' option_product_no='" + number + "' option_title='" + dimension + "'>" + options + "</select>"
                + "<div class='productAction'><a><span id='actionBuy'>구매하기</span></a></div></div>";
    }
    // 2026-12-05 직접 HTTP 관측(상품 45)의 가격 조합만 축약했다. JSON-LD price는 모든 색상에서 화면 할인가와 같고,
    // 화면 정상가·option_price는 정상가, product_sale_price는 할인가다. 금액은 fixture 값이다.
    private static String salePricedPage(int type) { return page(type).replace("\"price\":59990", "\"price\":39900"); }
    private static final String STOCK_OPTION_PRICE = "\\\"option_price\\\":59990";
    private static String replaceOnce(String text, String target, String replacement) {
        var index = text.indexOf(target);
        assertThat(index).isNotNegative();
        return text.substring(0, index) + replacement + text.substring(index + target.length());
    }
    @Test void salePricedJsonLdIsAcceptedForEveryProductWhenOptionPriceIsDisplayedRegular() {
        var html = salePricedPage(0);
        assertThat(html).doesNotContain("\"price\":59990").contains(STOCK_OPTION_PRICE);
        assertThat(AnkerProductVerifier.price(html, NOW)).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("39900"));
        assertThat(AnkerProductVerifier.aeroclipPrice(salePricedPage(1), NOW)).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("39900"));
        assertThat(AnkerProductVerifier.libertyPrice(salePricedPage(2), NOW)).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("39900"));
        assertThat(AnkerProductVerifier.libertyProPrice(salePricedPage(3), NOW)).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("39900"));
    }
    @Test void saleEqualToRegularAndJsonLdIsAccepted() {
        var html = page().replace("39,900원", "59,990원").replace("product_sale_price = 39900", "product_sale_price = 59990");
        assertThat(AnkerProductVerifier.price(html, NOW)).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("59990"));
    }
    @Test void jsonLdPriceMustMatchDisplayedRegularOrDisplayedSale() {
        var legacy = page(); var sale = salePricedPage(0);
        try (var logs = new LogCapture(AnkerProductVerifier.class)) {
            // JSON-LD가 화면 정상가도 할인가도 아니다.
            assertThat(AnkerProductVerifier.price(legacy.replace("\"price\":59990", "\"price\":49900"), NOW)).isEmpty();
            // 색상 일부만 할인가다.
            assertThat(AnkerProductVerifier.price(replaceOnce(legacy, "\"price\":59990", "\"price\":39900"), NOW)).isEmpty();
            // 새 구조에서 할인가가 화면 정상가보다 크다.
            assertThat(AnkerProductVerifier.price(sale.replace("59,990원", "29,990원"), NOW)).isEmpty();
            // 새 구조에서 script 할인가가 화면 할인가와 다르다.
            assertThat(AnkerProductVerifier.price(sale.replace("product_sale_price = 39900", "product_sale_price = 34000"), NOW)).isEmpty();
            // 새 구조에서 priceValidUntil이 없거나 72시간 안에 끝난다(NOW + 72시간 = 2026-11-02 09:00 KST).
            assertThat(AnkerProductVerifier.price(sale.replace("priceValidUntil", "priceValidFrom"), NOW)).isEmpty();
            assertThat(AnkerProductVerifier.price(sale.replace("2030-12-31 00:00", "2026-11-02 08:59"), NOW)).isEmpty();
            // 새 구조에서도 option_price는 화면 정상가 하나로만 대조한다(전부 또는 일부가 할인가면 거절).
            assertThat(AnkerProductVerifier.price(sale.replace(STOCK_OPTION_PRICE, "\\\"option_price\\\":39900"), NOW)).isEmpty();
            assertThat(AnkerProductVerifier.price(replaceOnce(sale, STOCK_OPTION_PRICE, "\\\"option_price\\\":39900"), NOW)).isEmpty();
            // 새 구조에서 할인가 행에 조건 문구가 있다.
            assertThat(AnkerProductVerifier.price(sale.replace("할인가</th>", "회원 할인가</th>"), NOW)).isEmpty();
            assertThat(logs.messages()).containsExactly(
                    "anker_price_check product_no=43 stage=DISPLAYED_REGULAR_PRICE", "anker_price_check product_no=43 stage=OFFER_PRICE_AMBIGUOUS",
                    "anker_price_check product_no=43 stage=DISPLAYED_SALE_PRICE", "anker_price_check product_no=43 stage=SCRIPT_SALE_PRICE",
                    "anker_price_check product_no=43 stage=OFFER_URL_OR_VALIDITY_PARSE", "anker_price_check product_no=43 stage=PRICE_VALID_UNTIL",
                    "anker_price_check product_no=43 stage=STOCK_STATE", "anker_price_check product_no=43 stage=STOCK_STATE",
                    "anker_price_check product_no=43 stage=SALE_ROW");
        }
    }
    @Test void rejectionLogsOnlyFixedProductNumberAndStage() {
        var html = page();
        try (var logs = new LogCapture(AnkerProductVerifier.class)) {
            assertThat(AnkerProductVerifier.price(html, NOW)).isPresent();
            assertThat(logs.messages()).isEmpty();
            // 2026-11-29 관측: 블랙프라이데이 할인 기간 종료가 72시간 안이면 할인가를 수용하지 않는다.
            assertThat(AnkerProductVerifier.price(html.replace("2030-12-31 00:00", "2026-10-31 00:00"), NOW)).isEmpty();
            assertThat(AnkerProductVerifier.price(html.replace("구매하기", "품절"), NOW)).isEmpty();
            assertThat(AnkerProductVerifier.price(html.replace("value='블랙'", "value='블랙' disabled"), NOW)).isEmpty();
            assertThat(AnkerProductVerifier.price(html.replace("product_sale_price = 39900", "product_sale_price = 34000"), NOW)).isEmpty();
            assertThat(AnkerProductVerifier.aeroclipPrice(html, NOW)).isEmpty();
            assertThat(logs.messages()).containsExactly(
                    "anker_price_check product_no=43 stage=PRICE_VALID_UNTIL", "anker_price_check product_no=43 stage=PURCHASE_AREA",
                    "anker_price_check product_no=43 stage=OPTION_VALUE", "anker_price_check product_no=43 stage=SCRIPT_SALE_PRICE",
                    "anker_price_check product_no=45 stage=CANONICAL");
            assertThat(logs.messages()).allSatisfy(text -> assertThat(text).doesNotContain("39,900", "59,990", "블랙", "<"));
        }
    }
    @Test void currentKoreanSlugCanonicalAndOfferUrlsAreAccepted() {
        // 2026-11-29 직접 HTTP 응답의 canonical·Offer URL 형태만 축약했다. 가격은 fixture 값이다.
        var slug = "https://ankerkorea.co.kr/product/앤커-사운드코어-p31ir60i-nc-노이즈캔슬링-무선-블루투스-이어폰-d1202/43/";
        var html = page().replace("https://ankerkorea.co.kr/product/anker/43/", slug);
        assertThat(AnkerProductVerifier.price(html, NOW)).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("39900"));
        assertThat(AnkerProductVerifier.price(html.replace("/43/?item_code", "/44/?item_code"), NOW)).isEmpty();
    }
    @Test void libertyProRequiresItsOwnModelAndFourOptions() {
        var html = page(3);
        assertThat(AnkerProductVerifier.libertyProPrice(html, NOW)).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("39900"));
        assertThat(AnkerProductVerifier.libertyPrice(html, NOW)).isEmpty();
        assertThat(AnkerProductVerifier.libertyProPrice(html.replace("P00000FY000C", "P00000FY000Z"), NOW)).isEmpty();
        assertThat(AnkerProductVerifier.libertyProPrice(html.replace("InStock", "OutOfStock"), NOW)).isEmpty();
        assertThat(OfficialStorePolicy.store(AnkerProductVerifier.PRO_URL)).isPresent();
        assertThat(OfficialStorePolicy.store("https://ankerkorea.co.kr/product/anker/154/?item_code=P00000BO000B")).isEmpty();
    }
    @Test void libertyProWaterRequiresExactManufacturerModelAndSpecification() {
        var url = AnkerLibertyProSpecificationVerifier.URL;
        var html = "<title>Soundcore Liberty 5 Pro | ワイヤレスイヤホンの製品情報 | Anker Japan 公式オンラインストア</title>"
                + "<link rel='canonical' href='" + url + "'><h1>Soundcore Liberty 5 Pro</h1>"
                + "<div class='pfs-text'><h3>IP55 防塵・防水規格</h3><p>IP55の防塵・防水規格に対応しています。</p></div>";
        assertThat(AnkerLibertyProSpecificationVerifier.matches(html)).isTrue();
        assertThat(AnkerLibertyProSpecificationVerifier.matches(html.replace("d1203", "d1202"))).isFalse();
        assertThat(AnkerLibertyProSpecificationVerifier.matches(html.replace("Liberty 5 Pro", "Liberty 5"))).isFalse();
        assertThat(AnkerLibertyProSpecificationVerifier.matches(html.replace("IP55", "IP54"))).isFalse();
        assertThat(AnkerLibertyProSpecificationVerifier.matches(html + "<h1>別のモデル</h1>")).isFalse();
    }
    @Test void libertyProAncRequiresExactManufacturerModelAndSupport() {
        var html = "<title>Soundcore Liberty 5 Pro | ワイヤレスイヤホンの製品情報 | Anker Japan 公式オンラインストア</title>"
                + "<link rel='canonical' href='" + AnkerLibertyProSpecificationVerifier.URL + "'><h1>Soundcore Liberty 5 Pro</h1>"
                + "<div class='pfs-text'><h3>Anker史上最高(※1)のノイズキャンセリング</h3>"
                + "<p>究極の静けさを実現する、ウルトラノイズキャンセリング 4.0を搭載。</p></div>";
        assertThat(AnkerLibertyProSpecificationVerifier.matchesAnc(html)).isTrue();
        assertThat(AnkerLibertyProSpecificationVerifier.matchesAnc(html.replace("d1203", "d1202"))).isFalse();
        assertThat(AnkerLibertyProSpecificationVerifier.matchesAnc(html.replace("搭載", "非搭載"))).isFalse();
        assertThat(AnkerLibertyProSpecificationVerifier.matches(html)).isFalse();
    }
    @Test void libertyRequiresItsOwnModelAndTwoOptions() {
        var html = page(2);
        assertThat(AnkerProductVerifier.libertyPrice(html, NOW)).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("39900"));
        assertThat(AnkerProductVerifier.aeroclipPrice(html, NOW)).isEmpty();
        assertThat(AnkerProductVerifier.libertyPrice(html.replace("P00000BO000C", "P00000BO000D"), NOW)).isEmpty();
        assertThat(AnkerProductVerifier.libertyPrice(html.replace("옵션선택", "사은품"), NOW)).isEmpty();
        assertThat(AnkerProductVerifier.libertyPrice(html.replace("InStock", "OutOfStock"), NOW)).isEmpty();
        assertThat(OfficialStorePolicy.store(AnkerProductVerifier.LIBERTY_URL)).isPresent();
        assertThat(OfficialStorePolicy.store("https://ankerkorea.co.kr/product/anker/40/?item_code=P00000BT000B")).isEmpty();
    }
    @Test void libertyAncRequiresExactManufacturerModelAndPositiveFeature() {
        var url = AnkerLibertySpecificationVerifier.URL;
        var html = "<title>soundcore Liberty 5 | Noise-Cancelling Earbuds with Dolby 3D Audio</title>"
                + "<link rel='canonical' href='" + url + "'><h1>soundcore Liberty 5 | Noise-Cancelling Earbuds with Dolby Audio</h1>"
                + "<meta name='description' content='Buy soundcore Liberty 5 earbuds with Dolby 3D Audio, adaptive ANC, and premium sound.'>"
                + "<strong>Real-Time Adaptive ANC 3.0:</strong>";
        assertThat(AnkerLibertySpecificationVerifier.matches(html)).isTrue();
        assertThat(AnkerLibertySpecificationVerifier.matches(html.replace("a3957", "a3954"))).isFalse();
        assertThat(AnkerLibertySpecificationVerifier.matches(html.replace("Liberty 5", "Liberty 4"))).isFalse();
        assertThat(AnkerLibertySpecificationVerifier.matches(html.replace("adaptive ANC", "without ANC"))).isFalse();
        assertThat(AnkerLibertySpecificationVerifier.matches(html.replace("Real-Time Adaptive ANC 3.0", "No ANC"))).isFalse();
    }
    @Test void aeroclipUsesOnlyItsOwnModelAndColorCodes() {
        var html = page(true);
        assertThat(AnkerProductVerifier.aeroclipPrice(html, NOW)).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("39900"));
        assertThat(AnkerProductVerifier.price(html, NOW)).isEmpty();
        assertThat(AnkerProductVerifier.aeroclipPrice(html.replace("P00000BT000C", "P00000BT000X"), NOW)).isEmpty();
        assertThat(AnkerProductVerifier.aeroclipPrice(html.replace("InStock", "OutOfStock"), NOW)).isEmpty();
        assertThat(OfficialStorePolicy.store(AnkerProductVerifier.AERO_URL)).isPresent();
        assertThat(OfficialStorePolicy.store("https://ankerkorea.co.kr/product/anker/45/?item_code=P00000BR000B")).isEmpty();
    }
    @Test void discountedPriceRequiresMatchingModelStockOptionsAndUnconditionalDisplay() {
        var html = page();
        assertThat(AnkerProductVerifier.price(html, NOW)).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("39900"));
        for (var invalid : List.of(html.replace("InStock", "OutOfStock"), html.replace("P00000BR000B", "P00000BR000Z"),
                html.replace("색상선택", "사은품"), html.replace("39,900원", "34,900원"), html.replace("product_sale_price = 39900", "product_sale_price = 34000"),
                html.replace("할인가</th>", "회원 할인가</th>"), html.replace("39,900원</span>", "39,900원<span>회원 전용</span></span>"), html.replace("구매하기", "품절"),
                html.replace("value='블랙'", "value='블랙' disabled"), html.replace("<a><span id='actionBuy'", "<a style='display:none'><span id='actionBuy'"),
                html.replace("2030-12-31 00:00", "2020-01-01 00:00"), html.replace("2030-12-31 00:00", "2026-10-30 23:00"), html.replace("0.00", "1000.00")))
            assertThat(AnkerProductVerifier.price(invalid, NOW)).isEmpty();
        assertThat(OfficialStorePolicy.store(AnkerProductVerifier.URL.replace("43", "44"))).isEmpty();
    }
    @Test void manufacturerSpecRequiresModelAndAffirmativeAncText() {
        var url = AnkerP31iSpecificationVerifier.URL;
        var page = "<title>Soundcore P31i | 完全ワイヤレスイヤホンの製品情報 | Anker Japan 公式オンラインストア</title>"
                + "<link rel='canonical' href='" + url + "'><h1>Soundcore P31i</h1>"
                + "<meta name='description' content='Soundcore P31iならAnker (アンカー) Japan 公式オンラインストア。アクティブノイズキャンセリング搭載。'>";
        assertThat(AnkerP31iSpecificationVerifier.matches(page)).isTrue();
        assertThat(AnkerP31iSpecificationVerifier.matches(page.replace("P31i", "P30i"))).isFalse();
        assertThat(AnkerP31iSpecificationVerifier.matches(page.replace("d1202", "d1201"))).isFalse();
        assertThat(AnkerP31iSpecificationVerifier.matches(page.replace("搭載", "非搭載"))).isFalse();
        assertThat(AnkerP31iSpecificationVerifier.matches(page + "<h1>他の製品</h1>")).isFalse();
    }
    @Test void aeroclipSpecRequiresExactModelAndOpenForm() {
        var name = AnkerProductVerifier.AERO_NAME;
        var html = "<title>에어로클립 오픈형 러닝 블루투스이어폰 A3388</title><h1>" + name + "</h1>"
                + "<link rel='canonical' href='https://ankerkorea.co.kr/product/anker/45/'>"
                + "<script type='application/ld+json'>{\"@type\":\"ProductGroup\",\"name\":\"" + name + "\",\"productGroupID\":\"cafe24_ankerkr_1_45\"}</script>";
        assertThat(AnkerAeroclipSpecificationVerifier.matches(html)).isTrue();
        assertThat(AnkerAeroclipSpecificationVerifier.matches(html.replace("오픈형", "커널형"))).isFalse();
        assertThat(AnkerAeroclipSpecificationVerifier.matches(html.replace("A3388", "A3389"))).isFalse();
        assertThat(AnkerAeroclipSpecificationVerifier.matches(html.replace("ankerkr_1_45", "ankerkr_1_43"))).isFalse();
        assertThat(AnkerAeroclipSpecificationVerifier.matches(html + "<h1>다른 모델</h1>")).isFalse();
    }

    // 표 기반 거절 사례: 상품 43 fixture에서 한 요소만 바꾸고 첫 거절 단계까지 고정한다.
    // 단계는 docs/troubleshooting/catalog-price-rejection-stages.md의 anker_price_check 로그 계약이다.
    private static final String LD = "<script type='application/ld+json'>";
    private static final String STOCK = "var option_stock_data = '";

    /** JSON-LD ProductGroup만 고쳐 다시 넣는다. 나머지 HTML은 그대로다. */
    static String group(String html, Consumer<ObjectNode> edit) {
        var start = html.indexOf(LD) + LD.length(); var end = html.indexOf("</script>", start);
        var node = (ObjectNode) JSON.readTree(html.substring(start, end)); edit.accept(node);
        return html.substring(0, start) + JSON.writeValueAsString(node) + html.substring(end);
    }
    static ObjectNode variant(ObjectNode group, int index) { return (ObjectNode) group.get("hasVariant").get(index); }
    static ObjectNode offer(ObjectNode group, int index) { return (ObjectNode) variant(group, index).get("offers"); }
    /** 이스케이프된 option_stock_data만 고쳐 다시 넣는다. */
    static String stock(String html, Consumer<ObjectNode> edit) {
        var start = html.indexOf(STOCK) + STOCK.length(); var end = html.indexOf("';", start);
        var node = (ObjectNode) JSON.readTree(html.substring(start, end).replace("\\\"", "\"").replace("\\\\", "\\"));
        edit.accept(node);
        return html.substring(0, start) + JSON.writeValueAsString(node).replace("\\", "\\\\").replace("\"", "\\\"") + html.substring(end);
    }
    static ObjectNode stockOf(ObjectNode stock, String code) { return (ObjectNode) stock.get(code); }
    private static void assertRejectedAt(String html, Instant now, String stage) {
        try (var logs = new LogCapture(AnkerProductVerifier.class)) {
            assertThat(AnkerProductVerifier.price(html, now)).isEmpty();
            assertThat(logs.messages()).containsExactly("anker_price_check product_no=43 stage=" + stage);
        }
    }
    private static Arguments reject(String name, String html, String stage) { return Arguments.of(name, html, stage); }

    static Stream<Arguments> rejectedPages() {
        var html = page(); var canonical = "<link rel='canonical' href='https://ankerkorea.co.kr/product/anker/43/'>";
        var select = html.substring(html.indexOf("<select"), html.indexOf("</select>") + "</select>".length());
        return Stream.of(
                reject("canonical 없음", html.replace(canonical, ""), "CANONICAL"),
                reject("canonical 2개", canonical + html, "CANONICAL"),
                reject("JSON-LD 파싱 실패", html + LD + "{broken</script>", "JSON_LD_PARSE"),
                reject("ProductGroup 없음", html.replace("\"@type\":\"ProductGroup\"", "\"@type\":\"ItemPage\""), "PRODUCT_GROUP"),
                reject("ProductGroup 2개", html + LD + html.substring(html.indexOf(LD) + LD.length(), html.indexOf("</script>")) + "</script>", "PRODUCT_GROUP"),
                reject("그룹명이 다른 모델", group(html, g -> g.put("name", AnkerProductVerifier.AERO_NAME)), "PRODUCT_GROUP_IDENTITY"),
                reject("그룹 ID가 다른 상품", group(html, g -> g.put("productGroupID", "cafe24_ankerkr_1_45")), "PRODUCT_GROUP_IDENTITY"),
                reject("variesBy에 구성 추가", group(html, g -> ((ArrayNode) g.get("variesBy")).add("구성")), "PRODUCT_GROUP_IDENTITY"),
                reject("variant 하나 누락", group(html, g -> ((ArrayNode) g.get("hasVariant")).remove(3)), "PRODUCT_GROUP_IDENTITY"),
                reject("variant 속성 2개", group(html, g -> ((ArrayNode) variant(g, 0).get("additionalProperty")).add(variant(g, 0).get("additionalProperty").get(0).deepCopy())), "VARIANT_OPTION"),
                reject("variant 속성명이 구성", group(html, g -> ((ObjectNode) variant(g, 0).get("additionalProperty").get(0)).put("name", "구성")), "VARIANT_OPTION"),
                reject("등록되지 않은 색상", group(html, g -> ((ObjectNode) variant(g, 0).get("additionalProperty").get(0)).put("value", "레드")), "VARIANT_OFFER"),
                reject("같은 색상 variant 중복", group(html, g -> ((ArrayNode) g.get("hasVariant")).set(1, variant(g, 0).deepCopy())), "VARIANT_OFFER"),
                reject("variant 이름이 다른 모델", group(html, g -> variant(g, 0).put("name", AnkerProductVerifier.AERO_NAME + " 블랙")), "VARIANT_OFFER"),
                reject("variant SKU가 다른 색상 코드", group(html, g -> variant(g, 0).put("sku", "cafe24_ankerkr_1_43_P00000BR000C")), "VARIANT_OFFER"),
                reject("품절", group(html, g -> offer(g, 2).put("availability", "https://schema.org/OutOfStock")), "VARIANT_OFFER"),
                reject("일시 품절", group(html, g -> offer(g, 2).put("availability", "https://schema.org/SoldOut")), "VARIANT_OFFER"),
                reject("예약 판매", group(html, g -> offer(g, 2).put("availability", "https://schema.org/PreOrder")), "VARIANT_OFFER"),
                reject("판매 종료", group(html, g -> offer(g, 2).put("availability", "https://schema.org/Discontinued")), "VARIANT_OFFER"),
                reject("KRW가 아닌 통화", group(html, g -> offer(g, 0).put("priceCurrency", "USD")), "VARIANT_OFFER"),
                reject("조건부 priceSpecification", group(html, g -> offer(g, 0).putObject("priceSpecification").put("price", 29900)), "VARIANT_OFFER"),
                reject("회원 대상 eligibleCustomerType", group(html, g -> offer(g, 0).put("eligibleCustomerType", "Member")), "VARIANT_OFFER"),
                reject("묶음 수량 eligibleQuantity", group(html, g -> offer(g, 0).putObject("eligibleQuantity").put("minValue", 2)), "VARIANT_OFFER"),
                reject("회원 등급 validForMemberTier", group(html, g -> offer(g, 0).put("validForMemberTier", "VIP")), "VARIANT_OFFER"),
                reject("대여 businessFunction", group(html, g -> offer(g, 0).put("businessFunction", "http://purl.org/goodrelations/v1#LeaseOut")), "VARIANT_OFFER"),
                reject("중고 상품", group(html, g -> offer(g, 0).put("itemCondition", "https://schema.org/UsedCondition")), "VARIANT_OFFER"),
                reject("리퍼 상품", group(html, g -> offer(g, 0).put("itemCondition", "https://schema.org/RefurbishedCondition")), "VARIANT_OFFER"),
                reject("Offer URL이 다른 상품", group(html, g -> offer(g, 0).put("url", "https://ankerkorea.co.kr/product/anker/44/?item_code=P00000BR000B")), "OFFER_URL"),
                reject("Offer URL이 다른 색상 코드", group(html, g -> offer(g, 0).put("url", "https://ankerkorea.co.kr/product/anker/43/?item_code=P00000BR000C")), "OFFER_URL"),
                reject("Offer URL에 추가 query", group(html, g -> offer(g, 0).put("url", "https://ankerkorea.co.kr/product/anker/43/?item_code=P00000BR000B&coupon=1")), "OFFER_URL"),
                reject("Offer URL에 fragment", group(html, g -> offer(g, 0).put("url", "https://ankerkorea.co.kr/product/anker/43/?item_code=P00000BR000B#member")), "OFFER_URL"),
                reject("priceValidUntil 없음", group(html, g -> offer(g, 0).remove("priceValidUntil")), "OFFER_URL_OR_VALIDITY_PARSE"),
                reject("priceValidUntil 시각 없는 형식", group(html, g -> offer(g, 0).put("priceValidUntil", "2030-12-31")), "OFFER_URL_OR_VALIDITY_PARSE"),
                reject("할인 기간이 이미 지남", group(html, g -> offer(g, 0).put("priceValidUntil", "2026-10-29 00:00")), "PRICE_VALID_UNTIL"),
                reject("가격 0", group(html, g -> { for (int i = 0; i < 4; i++) offer(g, i).put("price", 0); }), "OFFER_PRICE_FORMAT"),
                reject("가격 음수", group(html, g -> { for (int i = 0; i < 4; i++) offer(g, i).put("price", -59990); }), "OFFER_PRICE_FORMAT"),
                reject("가격 소수", group(html, g -> { for (int i = 0; i < 4; i++) offer(g, i).put("price", 59990.5); }), "OFFER_PRICE_FORMAT"),
                reject("가격 문자열에 쉼표", group(html, g -> { for (int i = 0; i < 4; i++) offer(g, i).put("price", "59,990"); }), "OFFER_PRICE_FORMAT"),
                reject("가격 9자리", group(html, g -> { for (int i = 0; i < 4; i++) offer(g, i).put("price", 100_000_000); }), "OFFER_PRICE_FORMAT"),
                reject("색상별 가격이 다름", group(html, g -> offer(g, 3).put("price", 49990)), "OFFER_PRICE_AMBIGUOUS"),
                reject("구매 옵션 select 없음", html.replace(select, ""), "OPTION_SELECT"),
                reject("구매 옵션 select 2개", html.replace(select, select + select), "OPTION_SELECT"),
                reject("옵션의 상품 번호가 다름", html.replace("option_product_no='43'", "option_product_no='45'"), "OPTION_SELECT"),
                reject("옵션 select 비활성", html.replace("<select product_type", "<select disabled product_type"), "OPTION_SELECT"),
                reject("등록되지 않은 옵션 추가", html.replace("</select>", "<option value='레드'>레드</option></select>"), "OPTION_VALUE"),
                reject("옵션 값과 표시가 다른 색상", html.replace("<option value='블랙'>블랙</option>", "<option value='블랙'>화이트</option>"), "OPTION_VALUE"),
                reject("같은 옵션 중복", html.replace("</select>", "<option value='블랙'>블랙</option></select>"), "OPTION_VALUE"),
                reject("옵션 하나 누락", html.replace("<option value='핑크'>핑크</option>", ""), "OPTION_SET"),
                reject("정상가 영역 없음", html.replace("id='span_product_price_text'", "id='other_price'"), "PURCHASE_AREA"),
                reject("할인가 영역 2개", html.replace("</table>", "<tr><th>할인가</th><td><span id='span_optimum_discount_price'>39,900원</span></td></tr></table>"), "PURCHASE_AREA"),
                reject("구매 버튼이 구매 영역 밖", html.replace("class='productAction'", "class='relatedAction'"), "PURCHASE_AREA"),
                reject("구매 버튼 문구가 판매 종료", html.replace("구매하기", "판매종료"), "PURCHASE_AREA"),
                reject("구매 버튼 hidden", html.replace("<a><span id='actionBuy'", "<a hidden><span id='actionBuy'"), "PURCHASE_AREA"),
                reject("구매 버튼 aria-hidden", html.replace("<a><span id='actionBuy'", "<a aria-hidden='true'><span id='actionBuy'"), "PURCHASE_AREA"),
                reject("구매 버튼 aria-disabled", html.replace("<a><span id='actionBuy'", "<a aria-disabled='true'><span id='actionBuy'"), "PURCHASE_AREA"),
                reject("구매 버튼 displaynone class", html.replace("<a><span id='actionBuy'", "<a class='displaynone'><span id='actionBuy'"), "PURCHASE_AREA"),
                reject("구매 버튼 visibility hidden", html.replace("<a><span id='actionBuy'", "<a style='visibility: hidden'><span id='actionBuy'"), "PURCHASE_AREA"),
                reject("할인가 숨김", html.replace("<td><span id='span_optimum", "<td style='display:none'><span id='span_optimum"), "PURCHASE_AREA"),
                reject("할인가 행 라벨이 쿠폰가", html.replace("<th>할인가</th>", "<th>쿠폰할인가</th>"), "SALE_ROW"),
                reject("할인가 행에 머리글 2개", html.replace("<th>할인가</th>", "<th>할인가</th><th>기간</th>"), "SALE_ROW"),
                reject("할인가 행에 쿠폰 조건", html.replace("39,900원</span>", "39,900원</span><em>쿠폰 적용 시</em>"), "SALE_ROW"),
                reject("할인가 행에 카드 조건", html.replace("39,900원</span>", "39,900원</span><em>카드 결제 시</em>"), "SALE_ROW"),
                reject("할인가 행에 구독 조건", html.replace("39,900원</span>", "39,900원</span><em>구독 고객</em>"), "SALE_ROW"),
                reject("할인가 행에 월 납부", html.replace("39,900원</span>", "39,900원</span><em>월 납부 금액</em>"), "SALE_ROW"),
                reject("할인가 행에 영문 member", html.replace("39,900원</span>", "39,900원</span><em>Member only</em>"), "SALE_ROW"),
                reject("할인가에 원 단위 없음", html.replace("39,900원</span>", "39,900</span>"), "DISPLAYED_PRICE_FORMAT"),
                reject("정상가가 다른 통화 표기", html.replace("59,990원</strong>", "$59.99</strong>"), "DISPLAYED_PRICE_FORMAT"),
                reject("할인가 숫자 없음", html.replace("39,900원</span>", ",원</span>"), "DISPLAYED_PRICE_FORMAT"),
                reject("표시 정상가가 구조화 가격과 다름", html.replace("59,990원</strong>", "69,990원</strong>"), "DISPLAYED_REGULAR_PRICE"),
                // 2026-12-02 운영 관측(#151 결정 대기): JSON-LD price가 할인가와 같아진 구조는 현재 수용하지 않는다.
                reject("구조화 가격이 할인가와 같음", group(html, g -> { for (int i = 0; i < 4; i++) offer(g, i).put("price", 39900); }), "DISPLAYED_REGULAR_PRICE"),
                reject("할인가가 정상가보다 큼", html.replace("39,900원</span>", "69,990원</span>").replace("product_sale_price = 39900", "product_sale_price = 69990"), "DISPLAYED_SALE_PRICE"),
                reject("할인가 0원", html.replace("39,900원</span>", "0원</span>").replace("product_sale_price = 39900", "product_sale_price = 0"), "DISPLAYED_SALE_PRICE"),
                reject("재고 데이터 없음", html.replace(STOCK, "var other_stock_data = '"), "STOCK_DATA"),
                reject("재고 데이터 2개", html + "<script>" + STOCK + "{}';</script>", "STOCK_DATA"),
                reject("스크립트 할인가 없음", html.replace("var product_sale_price = 39900;", ""), "SCRIPT_SALE_PRICE"),
                reject("스크립트 할인가가 여러 값", html + "<script>var product_sale_price = 29900;</script>", "SCRIPT_SALE_PRICE"),
                reject("재고 항목 수가 다름", stock(html, s -> s.remove("P00000BR000E")), "STOCK_OPTIONS"),
                reject("재고 항목의 색상명이 다름", stock(html, s -> stockOf(s, "P00000BR000B").put("option_value", "화이트")), "STOCK_STATE"),
                reject("판매 중 아님", stock(html, s -> stockOf(s, "P00000BR000D").put("is_selling", "F")), "STOCK_STATE"),
                reject("진열 안 함", stock(html, s -> stockOf(s, "P00000BR000D").put("is_display", "F")), "STOCK_STATE"),
                reject("자동 품절", stock(html, s -> stockOf(s, "P00000BR000D").put("is_auto_soldout", "T")), "STOCK_STATE"),
                reject("예약 판매 상태", stock(html, s -> stockOf(s, "P00000BR000D").put("is_reserve_stat", "Y")), "STOCK_STATE"),
                reject("옵션 가격이 정상가와 다름", stock(html, s -> stockOf(s, "P00000BR000D").put("option_price", 69990)), "STOCK_STATE"),
                reject("옵션 추가 금액", stock(html, s -> stockOf(s, "P00000BR000D").put("stock_price", "1000.00")), "STOCK_STATE"),
                reject("원 옵션 추가 금액", stock(html, s -> stockOf(s, "P00000BR000D").put("origin_option_added_price", "1000.00")), "STOCK_STATE"),
                reject("재고 JSON 깨짐", html.replace(STOCK, STOCK + "{broken"), "STOCK_PARSE"),
                reject("옵션 가격이 숫자가 아님", stock(html, s -> stockOf(s, "P00000BR000D").put("option_price", "N/A")), "STOCK_PARSE"));
    }
    @ParameterizedTest(name = "{0}") @MethodSource("rejectedPages")
    void rejectsEachUnconfirmedPurchaseConditionAtItsStage(String name, String html, String stage) {
        assertThat(AnkerProductVerifier.price(page(), NOW)).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("39900"));
        assertRejectedAt(html, NOW, stage);
    }
    @Test void missingOrOversizedInputIsRejectedBeforeParsing() {
        assertRejectedAt(null, NOW, "HTML_SIZE");
        assertRejectedAt(page(), null, "HTML_SIZE");
        assertRejectedAt(page() + " ".repeat(2_000_000), NOW, "HTML_SIZE");
        assertRejectedAt("", NOW, "CANONICAL");
    }
    @Test void discountMustRemainValidForTheWholeSeventyTwoHourPriceLifetimeInSeoulTime() {
        // NOW + 72시간 = 2026-11-02T00:00Z = 2026-11-02 09:00 KST. 만료 시각이 정확히 이 시각이면 수용하고 1분이라도 짧으면 보류한다.
        var exact = group(page(), g -> { for (int i = 0; i < 4; i++) offer(g, i).put("priceValidUntil", "2026-11-02 09:00"); });
        assertThat(AnkerProductVerifier.price(exact, NOW)).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("39900"));
        assertRejectedAt(exact.replace("2026-11-02 09:00", "2026-11-02 08:59"), NOW, "PRICE_VALID_UNTIL");
        // 한 색상의 할인 기간만 짧아도 전체 가격을 보류한다.
        assertRejectedAt(group(page(), g -> offer(g, 3).put("priceValidUntil", "2026-11-02 08:59")), NOW, "PRICE_VALID_UNTIL");
    }
    @Test void newConditionIsTheOnlyAcceptedItemCondition() {
        var html = group(page(), g -> { for (int i = 0; i < 4; i++) offer(g, i).put("itemCondition", "https://schema.org/NewCondition"); });
        assertThat(AnkerProductVerifier.price(html, NOW)).hasValueSatisfying(p -> assertThat(p).isEqualByComparingTo("39900"));
    }
    @Test void everyRegisteredProductLogsItsOwnFixedNumber() {
        try (var logs = new LogCapture(AnkerProductVerifier.class)) {
            assertThat(AnkerProductVerifier.aeroclipPrice(page(1).replace("구매하기", "품절"), NOW)).isEmpty();
            assertThat(AnkerProductVerifier.libertyPrice(page(2).replace("구매하기", "품절"), NOW)).isEmpty();
            assertThat(AnkerProductVerifier.libertyProPrice(page(3).replace("구매하기", "품절"), NOW)).isEmpty();
            assertThat(logs.messages()).containsExactly("anker_price_check product_no=45 stage=PURCHASE_AREA",
                    "anker_price_check product_no=40 stage=PURCHASE_AREA", "anker_price_check product_no=154 stage=PURCHASE_AREA");
        }
    }
}
