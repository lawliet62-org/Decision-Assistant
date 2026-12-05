package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;
import java.time.Instant;
import java.util.*;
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
}
