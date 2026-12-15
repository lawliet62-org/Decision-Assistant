package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import static org.assertj.core.api.Assertions.*;
import static com.decisionassistant.guidance.CatalogProduct.BrandStatus.*;

class CatalogBrandTest {
    @Test void validStatesSeparateNameAbsenceAndPendingVerification() {
        assertThat(CatalogBrand.validate(" Anker ", KNOWN, "anker-buds", "soundcore", "anker:1")).isEqualTo("Anker");
        assertThat(CatalogBrand.validate(null, UNBRANDED, "generic", "이어폰", "generic:1")).isNull();
        assertThat(CatalogBrand.validate(null, UNVERIFIED, "generic", "이어폰", "generic:1")).isNull();
        // 브랜드 존재를 알아도 이름이 조사 중일 수 있다. 미확인을 오류나 브랜드 없음으로 바꾸지 않는다.
        assertThat(CatalogBrand.validate(null, UNVERIFIED, "qcy-test", "이어폰", "qcy:1")).isNull();
        assertThat(CatalogBrand.validate("노브랜드", KNOWN, "generic", "제품", "generic:1")).isEqualTo("노브랜드");
    }
    @Test void inconsistentNameAndStatusAreRejected() {
        for (var brand : new String[] {null, "", " \t\n"}) {
            assertThatThrownBy(() -> CatalogBrand.validate(brand, KNOWN, "generic", "이어폰", "generic:1"))
                    .isInstanceOf(IllegalArgumentException.class).hasMessage("확인된 브랜드명이 누락되었습니다.");
        }
        for (var status : List.of(UNBRANDED, UNVERIFIED)) for (var brand : List.of("Anker", "", " ")) {
            assertThatThrownBy(() -> CatalogBrand.validate(brand, status, "generic", "이어폰", "generic:1"))
                    .isInstanceOf(IllegalArgumentException.class).hasMessage("브랜드 없음·미확인은 brandName을 null로 등록합니다.");
        }
        assertThatThrownBy(() -> CatalogBrand.validate("QCY", null, "generic", "제품", "generic:1"))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("brandStatus를 명시하세요.");
    }
    @Test void knownMarkersOnlyRejectUnbrandedClaims() {
        for (var source : List.of("qcy-test", "AirPods Pro", "앤커 사운드코어", "audio-technica-kr:1", "BOSE", "마샬", "젠하이저", "소니", "삼성", "LG")) {
            for (int field = 0; field < 3; field++) {
                var id = field == 0 ? source : "generic";
                var name = field == 1 ? source : "이어폰";
                var identity = field == 2 ? source : "generic:1";
                assertThatThrownBy(() -> CatalogBrand.validate(null, UNBRANDED, id, name, identity))
                        .as(source).isInstanceOf(IllegalArgumentException.class)
                        .hasMessage("브랜드가 확인되는 제품은 무브랜드로 등록할 수 없습니다.");
                // 같은 표식이어도 조사 중 상태는 허용한다.
                assertThat(CatalogBrand.validate(null, UNVERIFIED, id, name, identity)).as(source).isNull();
            }
        }
    }
    @Test void statusChangesRequireRevision() {
        var p = new CatalogProduct("generic-buds");
        p.register(1, "이어폰", "https://example.com/buds", "generic:1", List.of(), true, null, UNVERIFIED);
        assertThatThrownBy(() -> p.register(1, p.name(), p.purchaseUrl(), p.expectedIdentity(), p.facts(), true, null, UNBRANDED))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("카탈로그 수정 시 revision을 올려야 합니다.");
        assertThat(p.brandStatus()).isEqualTo(UNVERIFIED);
        p.register(2, p.name(), p.purchaseUrl(), p.expectedIdentity(), p.facts(), true, null, UNBRANDED);
        assertThat(p.brandStatus()).isEqualTo(UNBRANDED);
        p.register(3, p.name(), p.purchaseUrl(), p.expectedIdentity(), p.facts(), true, "노브랜드", KNOWN);
        assertThat(p.brandName()).isEqualTo("노브랜드");
    }
    @Test void importerRequiresExplicitConsistentStates() {
        var url = "https://qcystore.co.kr/product/buds/1000/";
        for (var status : List.of(UNBRANDED, UNVERIFIED))
            assertThatCode(() -> CatalogImporter.validate(new CatalogImporter.Entry("generic", 1, "이어폰", url, "generic:1", List.of(), true, null, status),
                    java.time.Instant.now())).as(status.name()).doesNotThrowAnyException();
        assertThatThrownBy(() -> CatalogImporter.validate(new CatalogImporter.Entry("generic", 1, "이어폰", url,
                "generic:1", List.of(), true, null, KNOWN), java.time.Instant.now())).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("확인된 브랜드명이 누락되었습니다.");
        assertThatThrownBy(() -> CatalogImporter.validate(new CatalogImporter.Entry("generic", 1, "이어폰", url,
                "generic:1", List.of(), true, null, null), java.time.Instant.now())).isInstanceOf(IllegalArgumentException.class)
                .hasMessage("brandStatus를 명시하세요.");
    }
    @Test void brandNameIsStrippedAndLimitedToTheColumnLength() {
        assertThat(CatalogBrand.validate("a".repeat(100), KNOWN, "generic", "이어폰", "generic:1")).hasSize(100);
        assertThat(CatalogBrand.validate(" " + "a".repeat(100) + " ", KNOWN, "generic", "이어폰", "generic:1")).isEqualTo("a".repeat(100));
        assertThatThrownBy(() -> CatalogBrand.validate("a".repeat(101), KNOWN, "generic", "이어폰", "generic:1"))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("브랜드명은 최대 100자입니다.");
    }
    @Test void knownBrandDoesNotInferOwnershipFromOtherMarkers() {
        // 판매처·호환 대상 표식이 있어도 KNOWN 이름은 등록값 그대로 유지한다(모기업 관계를 추론하지 않음).
        assertThat(CatalogBrand.validate("JBL", KNOWN, "jbl-tune-beam2", "JBL TUNE BEAM 2", "samsung-kr:JBLTBEAM2BLKAS")).isEqualTo("JBL");
        assertThat(CatalogBrand.validate("Anker", KNOWN, "anker-buds", "soundcore 이어폰", "anker:1")).isEqualTo("Anker");
    }
    @ParameterizedTest @ValueSource(strings = {"큐씨와이", "anker", "soundcore", "앤커", "사운드코어", "apple", "airpods", "애플", "audio-technica",
            "오디오테크니카", "bose", "보스", "marshall", "마샬", "sennheiser", "젠하이저", "sony", "소니", "samsung", "삼성", "lg", "엘지",
            "QCY", "Sony", "jbl", "JBL"})
    void everyKnownAliasBlocksUnbrandedClaim(String alias) {
        assertThatThrownBy(() -> CatalogBrand.validate(null, UNBRANDED, "generic", "무선 " + alias + " 이어폰", "generic:1"))
                .isInstanceOf(IllegalArgumentException.class);
    }
    @ParameterizedTest @ValueSource(strings = {"lgx-buds", "bosebuds", "sonya", "qcy2", "applepie", "xjbl", "samsungs"})
    void markersMatchOnlyWholeTokens(String text) {
        assertThat(CatalogBrand.validate(null, UNBRANDED, "generic", text, "generic:1")).isNull();
    }
    @Test void javaMarkersMatchTheLatestDatabaseBrandFunction() throws IOException {
        // BR-CAT-04: DB 직접 쓰기에도 같은 제약을 적용한다. 가장 마지막에 catalog_known_brand를 정의한 migration의 표식을 사용한다.
        var resolver = new org.springframework.core.io.support.PathMatchingResourcePatternResolver();
        String latest = null; int latestVersion = -1;
        for (var resource : resolver.getResources("classpath:db/migration/V*__*.sql")) {
            var sql = resource.getContentAsString(StandardCharsets.UTF_8);
            var version = Integer.parseInt(resource.getFilename().substring(1, resource.getFilename().indexOf("__")));
            if (sql.contains("FUNCTION catalog_known_brand") && version > latestVersion) { latest = sql; latestVersion = version; }
        }
        assertThat(latest).as("catalog_known_brand migration").isNotNull();
        var markers = new ArrayList<String>();
        var matcher = Pattern.compile("\\(\\^\\|\\[\\^a-z0-9\\]\\)\\(([^)]+)\\)").matcher(latest);
        while (matcher.find()) markers.addAll(List.of(matcher.group(1).split("\\|")));
        assertThat(markers).contains("qcy", "jbl", "lg");
        for (var marker : markers)
            assertThatThrownBy(() -> CatalogBrand.validate(null, UNBRANDED, "generic", "이어폰 " + marker, "generic:1"))
                    .as("V" + latestVersion + " marker " + marker).isInstanceOf(IllegalArgumentException.class);
    }
}
