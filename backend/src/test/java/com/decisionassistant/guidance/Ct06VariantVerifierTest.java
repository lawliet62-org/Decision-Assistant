package com.decisionassistant.guidance;

import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;
import java.util.function.Consumer;
import java.util.stream.Stream;
import static org.assertj.core.api.Assertions.assertThat;

class Ct06VariantVerifierTest {
    private static final String NAME = Ct06VariantVerifier.NAME;
    private static final String URL = "https://qcystore.co.kr/product/ct06/994/";
    private static final String[] COLORS = {"CT06 블랙", "CT06 화이트", "CT06 퍼플"};
    private static final String[] CODES = {"P0000BMG000F", "P0000BMG000G", "P0000BMG000J"};
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static String group() {
        var variants = new java.util.ArrayList<java.util.Map<String, Object>>();
        for (int i = 0; i < COLORS.length; i++) variants.add(java.util.Map.of("@type", "Product", "name", NAME + " " + COLORS[i],
                "color", COLORS[i], "sku", "cafe24_ylintlshop_1_994_" + CODES[i],
                "offers", java.util.Map.of("url", URL + "?item_code=" + CODES[i], "availability", "https://schema.org/InStock")));
        return JSON.writeValueAsString(java.util.Map.of("@type", "ProductGroup", "name", NAME, "productGroupID", "cafe24_ylintlshop_1_994",
                "variesBy", java.util.List.of("color"), "hasVariant", variants));
    }
    private static String html() {
        var html = new StringBuilder("<div class='xans-product-detail'><select product_type='product_option' option_product_no='994' option_title='색상'><option value='*'>선택</option>");
        for (int i = 0; i < COLORS.length; i++) html.append("<option value='").append(CODES[i]).append("'>").append(COLORS[i]).append("</option>");
        return html.append("</select></div>").toString();
    }
    private static boolean matches(String html, String json) { return Ct06VariantVerifier.matches(Jsoup.parse(html), JSON.readTree(json)); }
    @Test void requiresExactInStockColorsAndCorrespondingPurchasingOptions() {
        var html = html(); var group = group();
        assertThat(matches(html, group)).isTrue();
        assertThat(matches(html, group.replace("InStock", "OutOfStock"))).isFalse();
        assertThat(matches(html, group.replace("P0000BMG000J", "P0000BMG000K"))).isFalse();
        assertThat(matches(html, group.replace("CT06 퍼플", "CT06 블루"))).isFalse();
        assertThat(matches(html.replace("value='P0000BMG000F'", "value='P0000BMG000F' disabled"), group)).isFalse();
        assertThat(matches(html.replace("CT06 퍼플", "CT06 블루"), group)).isFalse();
        assertThat(matches(html.replace("</select>", "<option value='other'>다른 구성</option></select>"), group)).isFalse();
        assertThat(matches(html.replace("option_product_no='994'", "option_product_no='995'"), group)).isFalse();
    }

    // 표 기반 거절 사례: 기준 그룹·선택지는 통과하고, 한 요소만 바꾼 사본은 거절한다.
    private static String edit(Consumer<ObjectNode> change) {
        var node = (ObjectNode) JSON.readTree(group()); change.accept(node); return JSON.writeValueAsString(node);
    }
    private static ObjectNode variant(ObjectNode group, int index) { return (ObjectNode) group.get("hasVariant").get(index); }
    private static ObjectNode offer(ObjectNode group, int index) { return (ObjectNode) variant(group, index).get("offers"); }
    static Stream<Arguments> rejectedGroups() {
        return Stream.of(
                Arguments.of("Product 단일 상품", edit(g -> g.put("@type", "Product"))),
                Arguments.of("그룹명이 다른 모델", edit(g -> g.put("name", NAME.replace("CT06", "CT05")))),
                Arguments.of("그룹 ID가 다른 상품", edit(g -> g.put("productGroupID", "cafe24_ylintlshop_1_995"))),
                Arguments.of("variesBy에 구성 추가", edit(g -> ((ArrayNode) g.get("variesBy")).add("size"))),
                Arguments.of("variesBy가 색상 아님", edit(g -> ((ArrayNode) g.get("variesBy")).set(0, "선택"))),
                Arguments.of("variant 하나 누락", edit(g -> ((ArrayNode) g.get("hasVariant")).remove(2))),
                Arguments.of("variant 하나 추가", edit(g -> ((ArrayNode) g.get("hasVariant")).add(variant(g, 0).deepCopy()))),
                Arguments.of("같은 색상 variant 중복", edit(g -> ((ArrayNode) g.get("hasVariant")).set(1, variant(g, 0).deepCopy()))),
                Arguments.of("variant @type이 다름", edit(g -> variant(g, 0).put("@type", "IndividualProduct"))),
                Arguments.of("variant 이름이 다른 색상", edit(g -> variant(g, 0).put("name", NAME + " CT06 화이트"))),
                Arguments.of("variant SKU가 다른 색상 코드", edit(g -> variant(g, 0).put("sku", "cafe24_ylintlshop_1_994_P0000BMG000G"))),
                Arguments.of("한 색상 예약 판매", edit(g -> offer(g, 2).put("availability", "https://schema.org/PreOrder"))),
                Arguments.of("한 색상 판매 종료", edit(g -> offer(g, 2).put("availability", "https://schema.org/Discontinued"))),
                Arguments.of("재고 표기 없음", edit(g -> offer(g, 2).remove("availability"))),
                Arguments.of("Offer URL이 다른 상품", edit(g -> offer(g, 0).put("url", URL.replace("994", "995") + "?item_code=P0000BMG000F"))),
                Arguments.of("Offer URL이 다른 색상 코드", edit(g -> offer(g, 0).put("url", URL + "?item_code=P0000BMG000G"))),
                Arguments.of("Offer URL에 추가 query", edit(g -> offer(g, 0).put("url", URL + "?item_code=P0000BMG000F&coupon=1"))),
                Arguments.of("Offer URL에 fragment", edit(g -> offer(g, 0).put("url", URL + "?item_code=P0000BMG000F#member"))),
                Arguments.of("Offer URL 형식 오류", edit(g -> offer(g, 0).put("url", "https://qcystore.co.kr/product/ct06/994/?item_code=P0000BMG000F&x=|"))));
    }
    @ParameterizedTest(name = "{0}") @MethodSource("rejectedGroups")
    void rejectsGroupsThatDoNotMatchTheRegisteredColors(String name, String group) {
        assertThat(matches(html(), group())).isTrue();
        assertThat(matches(html(), group)).isFalse();
    }
    static Stream<Arguments> rejectedSelections() {
        var html = html(); var select = html.substring(html.indexOf("<select"), html.indexOf("</select>") + "</select>".length());
        return Stream.of(
                Arguments.of("구매 선택지 없음", html.replace(select, "")),
                Arguments.of("구매 선택지가 상세 영역 밖", html.replace("xans-product-detail", "xans-product-related")),
                Arguments.of("구매 선택지 2개", html.replace(select, select + select)),
                Arguments.of("선택지 제목이 구성", html.replace("option_title='색상'", "option_title='구성'")),
                Arguments.of("선택지 비활성", html.replace("<select product_type", "<select disabled product_type")),
                Arguments.of("코드와 색상 이름이 엇갈림", html.replace("value='P0000BMG000F'>CT06 블랙", "value='P0000BMG000G'>CT06 블랙")
                        .replace("value='P0000BMG000G'>CT06 화이트", "value='P0000BMG000F'>CT06 화이트")),
                Arguments.of("같은 색상 선택지 중복", html.replace("</select>", "<option value='P0000BMG000F'>CT06 블랙</option></select>")),
                Arguments.of("한 색상 선택지 누락", html.replace("<option value='P0000BMG000J'>CT06 퍼플</option>", "")));
    }
    @ParameterizedTest(name = "{0}") @MethodSource("rejectedSelections")
    void rejectsPurchaseSelectionsThatDoNotMatchTheRegisteredColors(String name, String html) {
        assertThat(matches(html(), group())).isTrue();
        assertThat(matches(html, group())).isFalse();
    }
    @Test void placeholderOptionsAreIgnored() {
        assertThat(matches(html().replace("</select>", "<option value='**'>---</option></select>"), group())).isTrue();
    }
}
