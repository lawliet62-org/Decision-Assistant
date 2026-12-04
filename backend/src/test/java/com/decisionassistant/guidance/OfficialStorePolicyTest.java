package com.decisionassistant.guidance;

import com.decisionassistant.decision.DecisionTypes.TemplateKey;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.ValueSource;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;
import static com.decisionassistant.guidance.DiscoveryContracts.*;
import static org.assertj.core.api.Assertions.*;

/** 판매처 등록표(docs/official-stores.md)의 허용 범위와 배제해야 하는 변형을 판매처별로 고정한다. */
class OfficialStorePolicyTest {
    private static final String BUDS4 = "https://www.samsung.com/sec/buds/galaxy-buds4/buy/?modelCode=SM-R540NZWAKOO";

    @ParameterizedTest(name = "{1} <- {0}")
    @CsvSource(delimiter = '|', textBlock = """
            https://www.samsung.com/sec/buds/galaxy-buds-fe-r400/SM-R400NZWAKOO/                       | samsung-kr
            https://www.samsung.com/sec/buds/galaxy-buds-fe-r400/SM-R400NZWAKOO                        | samsung-kr
            https://www.samsung.com/sec/monitors/odyssey-g5/LS27CG510EKXKR/                             | samsung-kr
            https://WWW.SAMSUNG.COM/sec/buds/galaxy-buds-fe-r400/SM-R400NZWAKOO/                       | samsung-kr
            https://www.samsung.com:443/sec/buds/galaxy-buds-fe-r400/SM-R400NZWAKOO/                   | samsung-kr
            https://www.samsung.com/sec/buds/galaxy-buds4/buy/?modelCode=SM-R540NZWAKOO                | samsung-kr
            https://www.samsung.com/sec/harman-life-style-audio/jbl-earphone-tunebeam2-d2c/JBLTBEAM2BLKAS/ | jbl-samsung-kr
            https://www.apple.com/kr/shop/buy-airpods/airpods-pro-3                                     | apple-kr
            https://www.apple.com/kr/shop/product/MX2D3KH/A                                             | apple-kr
            https://www.lge.co.kr/product/monitors/27gs85q                                              | lg-kr
            https://www.lge.co.kr/notebook/model-a/                                                     | lg-kr
            https://store.sony.co.kr/product-view/128838586                                             | sony-kr
            https://store.sony.co.kr/product-view/109871591/                                            | sony-kr
            https://www.bose.co.kr/357/?idx=307                                                         | bose-kr
            https://ankerkorea.co.kr/product/detail.html?product_no=43                                  | anker-kr
            https://ankerkorea.co.kr/product/detail.html?product_no=154                                 | anker-kr
            https://ankerkorea.co.kr/product/p31i/43/                                                   | anker-kr
            https://ankerkorea.co.kr/product/p31i/43/?item_code=P00000BR000B                            | anker-kr
            https://ankerkorea.co.kr/product/liberty/154/?item_code=P00000FY000D                        | anker-kr
            https://www.marshall.com/kr/ko/product/motif-ii-anc?pid=1006450                             | marshall-kr
            https://www.marshall.com/kr/ko/product/minor-iv?pid=1006653                                 | marshall-kr
            https://kr.sennheiser-hearing.com/product/detail.html?product_no=731                        | sennheiser-kr
            https://kr.sennheiser-hearing.com/product/모멘텀-트루-와이어리스-5/731/?item_code=P0000BCD000F     | sennheiser-kr
            https://audio-technica.co.kr/product/ath-sq1tw2nc/955/                                      | audio-technica-kr
            https://audio-technica.co.kr/product/ath-ac5tw/921                                          | audio-technica-kr
            https://qcystore.co.kr/product/detail.html?product_no=1033                                  | qcy-kr
            https://qcystore.co.kr/product/detail.html?cate_no=1&product_no=1033                        | qcy-kr
            https://qcystore.co.kr/product/이어폰/1033/category/1/                                       | qcy-kr
            https://smartstore.naver.com/ylintl/products/123                                            | qcy-naver
            """)
    void registeredProductPagesResolveToTheirStore(String url, String store) {
        assertThat(OfficialStorePolicy.store(url)).map(OfficialStorePolicy.Store::id).contains(store);
    }

    @Test void everyManifestPurchaseUrlIsARegisteredProductPage() throws Exception {
        try (var in = getClass().getResourceAsStream("/catalog/earbuds.json")) {
            for (var entry : new tools.jackson.databind.ObjectMapper().readValue(in, CatalogImporter.Entry[].class))
                assertThat(OfficialStorePolicy.store(entry.purchaseUrl())).as(entry.id()).isPresent();
        }
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            // 삼성닷컴: 다른 카테고리·모델 경로 누락·추가 경로·호스트 변형
            "https://www.samsung.com/sec/audio-video/galaxy-buds-fe-r400/SM-R400NZWAKOO/",
            "https://www.samsung.com/sec/buds/galaxy-buds-fe-r400/",
            "https://www.samsung.com/sec/buds/galaxy-buds-fe-r400/SM-R400NZWAKOO/extra/",
            "https://www.samsung.com/us/buds/galaxy-buds-fe-r400/SM-R400NZWAKOO/",
            "https://samsung.com/sec/buds/galaxy-buds-fe-r400/SM-R400NZWAKOO/",
            "https://www.samsung.com.evil.example/sec/buds/galaxy-buds-fe-r400/SM-R400NZWAKOO/",
            // 버즈4: 고정된 SKU 한 개만 허용한다(docs/official-stores.md). 끝 slash·대소문자 변형으로 우회할 수 없다.
            "https://www.samsung.com/sec/buds/galaxy-buds4/buy/?modelCode=SM-R540NZKAKOO",
            "https://www.samsung.com/sec/buds/galaxy-buds4/buy/",
            "https://www.samsung.com/sec/buds/galaxy-buds4/buy/?modelCode=SM-R540NZWAKOO&color=white",
            "https://www.samsung.com/sec/buds/galaxy-buds4/buy/?modelCode=SM-R540NZWAKOO#reviews",
            "https://www.samsung.com/sec/buds/galaxy-buds4/buy?modelCode=SM-R540NZKAKOO",
            "https://www.samsung.com/sec/buds/galaxy-buds4/buy?modelCode=SM-R540NZWAKOO",
            "https://www.samsung.com/sec/buds/galaxy-buds4/buy",
            "https://www.samsung.com/sec/buds/galaxy-buds4/BUY/?modelCode=SM-R540NZKAKOO",
            // JBL: 고정 블랙 SKU 경로만
            "https://www.samsung.com/sec/harman-life-style-audio/jbl-earphone-tunebeam2-d2c/JBLTBEAM2BLKAS",
            "https://www.samsung.com/sec/harman-life-style-audio/jbl-earphone-tunebeam2-d2c/JBLTBEAM2WHTAS/",
            "https://www.samsung.com/sec/harman-life-style-audio/jbl-earphone-tunebeam2-d2c/JBLTBEAM2BLKAS/?color=black",
            "https://www.samsung.com/sec/harman-life-style-audio/jbl-earphone-tunebeam2-d2c/JBLTBEAM2BLKAS/#spec",
            "https://www.samsung.com/sec/harman-life-style-audio/jbl-earphone-tunebeam2-d2c/jbltbeam2blkas/",
            // Apple: /kr/shop/ 구매·상품 경로 밖
            "https://www.apple.com/kr/shop/bag",
            "https://www.apple.com/kr/shop/buy-airpods/",
            "https://www.apple.com/us/shop/buy-airpods/airpods-pro-3",
            "https://www.apple.com/kr/airpods-pro/",
            "https://www.apple.com/KR/shop/buy-airpods/airpods-pro-3",
            "https://apple.com/kr/shop/buy-airpods/airpods-pro-3",
            // LG: 모니터·노트북 개별 상품 경로 밖
            "https://www.lge.co.kr/product/tvs/oled65",
            "https://www.lge.co.kr/monitors/27gs85q/extra",
            "https://www.lge.co.kr/monitors/",
            "https://lge.co.kr/product/monitors/27gs85q",
            // 소니: 등록 상품 번호만, query 금지
            "https://store.sony.co.kr/product-view/128838587",
            "https://store.sony.co.kr/product-view/128838586?option=other",
            "https://store.sony.co.kr/products/audio/wireless_earphones",
            // BOSE: 상품 307 한 개
            "https://www.bose.co.kr/357/?idx=308",
            "https://www.bose.co.kr/357/",
            "https://www.bose.co.kr/357/?idx=307&color=blue",
            "https://www.bose.co.kr/358/?idx=307",
            // 앤커: 등록 상품 번호와 색상 코드만
            "https://ankerkorea.co.kr/product/detail.html?product_no=44",
            "https://ankerkorea.co.kr/product/detail.html",
            "https://ankerkorea.co.kr/product/detail.html?product_no=43&cate_no=1",
            "https://ankerkorea.co.kr/product/p31i/44/",
            "https://ankerkorea.co.kr/product/p31i/43/?item_code=P00000BR000F",
            "https://ankerkorea.co.kr/product/p31i/43/?item_code=P00000BT000B",
            "https://ankerkorea.co.kr/product/detailXhtml?product_no=43",
            // Marshall: 경로와 pid 쌍
            "https://www.marshall.com/kr/ko/product/motif-ii-anc?pid=1006653",
            "https://www.marshall.com/kr/ko/product/minor-iv?pid=1006450",
            "https://www.marshall.com/kr/ko/product/motif-ii-anc",
            "https://www.marshall.com/kr/ko/product/motif-ii-anc?pid=1006450&color=cream",
            "https://www.marshall.com/kr/en/product/motif-ii-anc?pid=1006450",
            // 젠하이저: 상품 731과 색상 코드
            "https://kr.sennheiser-hearing.com/product/detail.html?product_no=732",
            "https://kr.sennheiser-hearing.com/product/detail.html?product_no=731&cate_no=1",
            "https://kr.sennheiser-hearing.com/product/모멘텀-트루-와이어리스-5/731/?item_code=P0000BCD000A",
            "https://kr.sennheiser-hearing.com/product/모멘텀-트루-와이어리스-4/731/",
            // 오디오테크니카: 모델·상품 번호 쌍, query·fragment 금지
            "https://audio-technica.co.kr/product/ath-ac5tw/955/",
            "https://audio-technica.co.kr/product/ath-sq1tw2nc/955/?color=black",
            "https://audio-technica.co.kr/product/ath-sq1tw2nc/955/#detail",
            // QCY 공식몰: 상품 번호가 있는 경로만 허용한다(detail.html과 글자만 비슷한 경로는 거절).
            "https://qcystore.co.kr/product/detail.html",
            "https://qcystore.co.kr/product/detail.html?product_no=abc",
            "https://qcystore.co.kr/product/detail.html?cate_no=1",
            "https://qcystore.co.kr/product/detailXhtml",
            "https://qcystore.co.kr/product/detailXhtml?product_no=1033",
            "https://qcystore.co.kr/product/qcy-buds/",
            "https://qcystore.co.kr/products/qcy-buds/1033/",
            "https://qcystore.co.kr/Product/qcy-buds/1033/",
            "https://www.qcystore.co.kr/product/qcy-buds/1033/",
            "https://qcystore.co.kr.evil.example/product/detail.html?product_no=1033",
            // QCY 스마트스토어: ylintl 판매자의 숫자 상품만
            "https://smartstore.naver.com/other/products/123",
            "https://smartstore.naver.com/ylintl/products/abc",
            "https://smartstore.naver.com/ylintl/category/123",
            "https://shopping.naver.com/ylintl/products/123",
    })
    void unregisteredVariantsAreRejected(String url) {
        assertThat(OfficialStorePolicy.store(url)).isEmpty();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {
            "http://qcystore.co.kr/product/detail.html?product_no=1033",
            "https://user@qcystore.co.kr/product/detail.html?product_no=1033",
            "https://qcystore.co.kr@evil.example/product/1033",
            "https://qcystore.co.kr:8443/product/detail.html?product_no=1033",
            "https://qcystore.co.kr/product/%2e%2e/detail.html?product_no=1033",
            "https://qcystore.co.kr/product/qcy%2Fbuds/1033/",
            "https://qcystore.co.kr/product/qcy%5Cbuds/1033/",
            "https://qcystore.co.kr/product/qcy%25buds/1033/",
            "https://qcystore.co.kr/product/other/../qcy/1033/",
            "https://qcystore.co.kr/product/./qcy/1033/",
            "ftp://qcystore.co.kr/product/detail.html?product_no=1033",
            "qcystore.co.kr/product/detail.html?product_no=1033",
            "https://qcystore.co.kr/product/qcy buds/1033/",
            " "
    })
    @NullAndEmptySource
    void unsafeOrMalformedUrlsAreRejectedWithoutThrowing(String url) {
        assertThat(OfficialStorePolicy.store(url)).isEmpty();
    }

    @Test void buds4AliasesAreNotTheRegisteredPage() {
        // 끝 slash만 다른 주소도 다른 SKU를 가리킬 수 있으므로 등록 페이지와 같은 상품으로 보지 않는다.
        assertThat(OfficialProductParser.samePage(BUDS4, BUDS4)).isTrue();
        assertThat(OfficialProductParser.samePage(BUDS4, "https://www.samsung.com/sec/buds/galaxy-buds4/buy?modelCode=SM-R540NZKAKOO")).isFalse();
        assertThat(OfficialProductParser.samePage(BUDS4, "https://www.samsung.com/sec/buds/galaxy-buds4/buy?modelCode=SM-R540NZWAKOO")).isFalse();
    }

    @Test void imagesAreLimitedToHttpsOnTheStoreImageHosts() {
        var qcy = OfficialStorePolicy.store("https://qcystore.co.kr/product/detail.html?product_no=1033").orElseThrow();
        var page = "https://qcystore.co.kr/product/detail.html?product_no=1033";
        assertThat(OfficialStorePolicy.image(qcy, page, "/web/product/buds.jpg")).isEqualTo("https://qcystore.co.kr/web/product/buds.jpg");
        assertThat(OfficialStorePolicy.image(qcy, page, "https://qcystore.co.kr/web/a.jpg")).isEqualTo("https://qcystore.co.kr/web/a.jpg");
        assertThat(OfficialStorePolicy.image(qcy, page, "//qcystore.co.kr/web/a.jpg")).isEqualTo("https://qcystore.co.kr/web/a.jpg");
        assertThat(OfficialStorePolicy.image(qcy, page, "https://qcystore.co.kr:443/web/a.jpg")).isEqualTo("https://qcystore.co.kr:443/web/a.jpg");
        var prefix = "https://qcystore.co.kr/";
        var longest = prefix + "a".repeat(2048 - prefix.length());
        assertThat(OfficialStorePolicy.image(qcy, page, longest)).isEqualTo(longest);
        for (var rejected : new String[] {null, "", "  ", "http://qcystore.co.kr/web/a.jpg", "https://user@qcystore.co.kr/web/a.jpg",
                "https://qcystore.co.kr:8443/web/a.jpg", "https://images.samsung.com/a.jpg", "//evil.example/a.jpg",
                "https://qcystore.co.kr.evil.example/a.jpg", longest + "a", "data:image/png;base64,AAAA"})
            assertThat(OfficialStorePolicy.image(qcy, page, rejected)).as(String.valueOf(rejected)).isNull();
        var bose = OfficialStorePolicy.store("https://www.bose.co.kr/357/?idx=307").orElseThrow();
        assertThat(OfficialStorePolicy.image(bose, "https://www.bose.co.kr/357/?idx=307", "/data/item/a.jpg")).isNull();
    }

    @Test void searchScopesUseOnlyRegisteredCategoryPathsInOneQuery() {
        var expected = Map.of(
                TemplateKey.EARBUDS, "(site:qcystore.co.kr/product/ OR site:www.samsung.com/sec/buds/ OR site:www.apple.com/kr/shop/buy-airpods/)",
                TemplateKey.LAPTOP, "(site:www.samsung.com/sec/galaxybook/ OR site:www.lge.co.kr/notebook/ OR site:www.lge.co.kr/product/notebook/ OR site:www.apple.com/kr/shop/buy-mac/)",
                TemplateKey.PHONE, "(site:www.samsung.com/sec/smartphones/ OR site:www.apple.com/kr/shop/buy-iphone/)",
                TemplateKey.TABLET, "(site:www.samsung.com/sec/tablets/ OR site:www.apple.com/kr/shop/buy-ipad/)",
                TemplateKey.MONITOR, "(site:www.samsung.com/sec/monitors/ OR site:www.lge.co.kr/monitors/ OR site:www.lge.co.kr/product/monitors/)");
        for (var key : TemplateKey.values()) {
            if (key == TemplateKey.CUSTOM) {
                assertThatThrownBy(() -> OfficialStorePolicy.searchScope(key)).isInstanceOf(IllegalArgumentException.class)
                        .hasMessage("추천 템플릿이 없습니다.");
                continue;
            }
            assertThat(OfficialStorePolicy.searchScope(key)).as(key.name()).isEqualTo(expected.get(key));
            // 각 site: 범위는 등록 판매처의 같은 카테고리 상품 주소를 포함해야 한다.
            for (var site : expected.get(key).replaceAll("[()]", "").split(" OR "))
                assertThat(site).as(key + " " + site).startsWith("site:").endsWith("/");
        }
    }

    @Test void sourceKindsClassifyOnlyByExactHostsAndNeverCertifyStoresWithoutVerifiedOffer() {
        var store = "https://qcystore.co.kr/product/detail.html?product_no=1033";
        assertThat(OfficialStorePolicy.sourceKind(store, false)).isEqualTo(OfficialStorePolicy.SourceKind.WEB);
        assertThat(OfficialStorePolicy.sourceKind(store, true)).isEqualTo(OfficialStorePolicy.SourceKind.OFFICIAL_STORE);
        assertThat(OfficialStorePolicy.sourceKind("https://youtu.be/abc", true)).isEqualTo(OfficialStorePolicy.SourceKind.OFFICIAL_STORE);
        for (var video : new String[] {"https://youtu.be/abc", "https://www.youtube.com/watch?v=1", "https://m.youtube.com/watch?v=1",
                "https://YOUTUBE.com/watch?v=1", "https://vimeo.com/1", "https://www.vimeo.com/1"})
            assertThat(OfficialStorePolicy.sourceKind(video, false)).as(video).isEqualTo(OfficialStorePolicy.SourceKind.VIDEO);
        for (var blog : new String[] {"https://blog.naver.com/a/1", "https://m.blog.naver.com/a/1", "https://review.tistory.com/1", "https://medium.com/@a/b"})
            assertThat(OfficialStorePolicy.sourceKind(blog, false)).as(blog).isEqualTo(OfficialStorePolicy.SourceKind.BLOG);
        for (var web : new String[] {"https://youtube.com.evil.example/watch", "https://blog.naver.com.evil.example/a", "https://cafe.naver.com/a",
                "not a url", null})
            assertThat(OfficialStorePolicy.sourceKind(web, false)).as(String.valueOf(web)).isEqualTo(OfficialStorePolicy.SourceKind.WEB);
    }

    @Test void compatibilityVerificationAppliesOnlyToCurrentOfficialAndCatalogOffers() {
        assertThat(OfficialStorePolicy.verifiesCompatibility(null)).isFalse();
        assertThat(OfficialStorePolicy.verifiesCompatibility(offer(OfficialStorePolicy.VERSION))).isTrue();
        assertThat(OfficialStorePolicy.verifiesCompatibility(offer(CatalogProperties.VERSION))).isTrue();
        assertThat(OfficialStorePolicy.verifiesCompatibility(offer("official-kr-v1"))).isFalse();
        assertThat(OfficialStorePolicy.verifiesCompatibility(offer(null))).isFalse();
        assertThat(OfficialStorePolicy.description()).isEqualTo(
                new OfficialStorePolicy.Description("official-kr-v2", "KOREAN_OFFICIAL_STORES", "OBSERVED_KRW_PRICE"));
    }

    private static OfficialOffer offer(String version) {
        return new OfficialOffer("https://qcystore.co.kr/product/detail.html?product_no=1033", "QCY 공식몰", BigDecimal.TEN, "KRW",
                null, Instant.parse("2026-11-01T00:00:00Z"), "판매가", version);
    }
}
