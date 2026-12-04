package com.decisionassistant.guidance;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.time.Instant;

import static com.decisionassistant.guidance.DiscoveryContracts.*;
import static org.assertj.core.api.Assertions.assertThat;

/** BR-DISC-02: 분리된 단위와 기본 장착 사양만 정규화하고 원문 인용과 UNREVIEWED를 보존한다. */
class SpecNormalizerTest {
    private static final String URL = "https://www.lge.co.kr/product/notebook/model8";
    private static final Instant FETCHED = Instant.parse("2026-12-01T00:00:00Z");

    private static ProductFact normalize(String factName, String label, String value) {
        return SpecNormalizer.fact(new EvidenceBlock("b0", "model8", factName, label, value, label + ": " + value), URL, FETCHED);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', nullValues = "NULL", value = {
            "메모리|메모리 (GB)|16|16 GB|basic-spec-v1",
            "메모리|메모리 (gb)|16|16 GB|basic-spec-v1",
            "메모리|메모리|16GB|16 GB|basic-spec-v1",
            "메모리|메모리|16 gb|16 GB|basic-spec-v1",
            "메모리|메모리|16GB (LPDDR5x)|16 GB|basic-spec-v1",
            "저장공간|SSD|1.5TB|1.5 TB|basic-spec-v1",
            "저장공간|저장 공간 (TB)|1|1 TB|basic-spec-v1",
            "저장공간|SSD|256GB + 확장 슬롯 1|256 GB|basic-spec-v1",
            "저장공간|SSD|256GB (NVMe) + 확장 슬롯 1 (M.2)|256 GB|basic-spec-v1",
            "메모리|메모리|16|16|NULL",
            "메모리|메모리 (MB)|16384|16384|NULL",
            "메모리|메모리|최대 32GB|최대 32GB|NULL",
            "메모리|메모리|16/32GB|16/32GB|NULL",
            "메모리|메모리|16GB 또는 32GB|16GB 또는 32GB|NULL",
            "메모리|메모리|8~16GB|8~16GB|NULL",
            "메모리|메모리|16GB 옵션|16GB 옵션|NULL",
            // 괄호 안 조건 문구도 기본 장착 값의 정규화를 막는다.
            "메모리|메모리|16GB (최대 32GB)|16GB (최대 32GB)|NULL",
            "메모리|메모리|16GB (8GB/16GB)|16GB (8GB/16GB)|NULL",
            "저장공간|SSD|512GB (256GB~1TB)|512GB (256GB~1TB)|NULL",
            "메모리|메모리|１６GB|１６GB|NULL",
            "메모리|메모리|16 GiB|16 GiB|NULL",
            "주사율|주사율 (Hz)|120|120 Hz|basic-spec-v1",
            "주사율|주사율|120|120|NULL",
            "주사율|주사율|120Hz|120Hz|NULL",
            "주사율|주사율 (Hz)|60~120|60~120|NULL",
            "ANC 지원|ANC|탑재|지원|basic-spec-v1",
            "ANC 지원|ANC|YES|지원|basic-spec-v1",
            "ANC 지원|ANC|Supported|지원|basic-spec-v1",
            "ANC 지원|ANC|No|미지원|basic-spec-v1",
            "ANC 지원|ANC|지원하지 않음|미지원|basic-spec-v1",
            "ANC 지원|ANC|지원 안 함|지원 안 함|NULL",
            "펜 지원|펜 지원|있음|지원|basic-spec-v1",
            "해상도|해상도|2560 x 1440|2560 x 1440|NULL"})
    void normalizesOnlyUnconditionalBasicValues(String factName, String label, String raw, String value, String version) {
        var fact = normalize(factName, label, raw);
        assertThat(fact.value()).isEqualTo(value);
        assertThat(fact.normalizationVersion()).isEqualTo(version);
    }

    @Test void keepsTheOriginalQuoteSourceAndUnreviewedStatus() {
        var fact = normalize("저장공간", "SSD", "256GB + 확장 슬롯 1");
        assertThat(fact).isEqualTo(new ProductFact("저장공간", "256 GB", URL, "SSD: 256GB + 확장 슬롯 1", FETCHED,
                "UNREVIEWED", SpecNormalizer.VERSION));
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "메모리|8GB|SSD 512GB RAM 8GB|true",
            "메모리|512GB|SSD 512GB RAM 8GB|false",
            "저장공간|512GB|SSD 512GB RAM 8GB|true",
            "메모리|16GB|16GB 메모리|true",
            "메모리|16GB|그래픽 메모리 16GB|false",
            "메모리|16GB|VRAM 16GB|false",
            "메모리|8GB|DRAM 8GB|false",
            "주사율|120Hz|주사율: 120Hz|true",
            "주사율|120Hz|120Hz 지원|false",
            "해상도|2560x1440|Resolution 2560x1440|true",
            "전용 앱|지원|전용 앱 지원|true",
            "전용 앱|지원|전용 기능 지원|false",
            "기기별 추가 기능|공간 음향|iOS 전용 공간 음향|true",
            "기기별 추가 기능|공간 음향|공간 음향|false",
            "OS|Windows 11|운영체제: Windows 11|true",
            "OS|Windows 11|Windows 11|false",
            "OS|Android|OS: Android 앱 지원|false",
            "ANC 지원|지원|무엇이든|true"})
    void fieldMatchesRequiresTheFieldNameNextToTheValue(String name, String value, String quote, boolean expected) {
        assertThat(SpecNormalizer.fieldMatches(name, value, quote)).isEqualTo(expected);
    }
}
