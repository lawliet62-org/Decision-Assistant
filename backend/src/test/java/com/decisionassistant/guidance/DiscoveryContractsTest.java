package com.decisionassistant.guidance;

import com.decisionassistant.template.IntakeTemplates;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import java.math.BigDecimal;
import java.util.*;
import java.util.stream.Stream;
import static com.decisionassistant.decision.DecisionTypes.TemplateKey.*;
import static com.decisionassistant.guidance.DiscoveryContracts.*;
import static org.assertj.core.api.Assertions.*;

class DiscoveryContractsTest {
    private static DiscoveryRequest request(String version, String use, List<String> uses, Map<String, String> requirements,
                                            Boolean search, Boolean collection, Boolean ai, Boolean sensitive) {
        return new DiscoveryRequest(version, use, uses, new BigDecimal("200000"), "Android", search, collection, ai, sensitive, requirements);
    }

    @Test void selectedUsesPrefersListIncludingEmptyListOverLegacySingleUse() {
        assertThat(request("intake-v2", "출퇴근", List.of(), null, true, true, true, true).selectedUses()).isEmpty();
        assertThat(request("intake-v2", "출퇴근", List.of("운동"), null, true, true, true, true).selectedUses()).containsExactly("운동");
        assertThat(request("intake-v1", "출퇴근", null, null, true, true, true, true).selectedUses()).containsExactly("출퇴근");
        assertThat(request("intake-v1", null, null, null, true, true, true, true).selectedUses()).isEmpty();
        assertThat(request("intake-v1", null, null, null, true, true, true, true).selectedRequirements()).isEmpty();
    }

    @Test void normalizationUsesTemplateOrderAndDropsUnknownSelectionsWithoutTouchingConsentOrBudget() {
        var template = new IntakeTemplates().required(EARBUDS);
        var requirements = new LinkedHashMap<String, String>();
        requirements.put("unknown", "x"); requirements.put("anc", "required");
        var original = request("intake-v2", "통화", List.of("음악", "출퇴근", "음악", "게임"), requirements, true, true, true, true);
        var normalized = original.normalized(template);
        assertThat(normalized.uses()).containsExactly("출퇴근", "음악");
        assertThat(normalized.use()).isNull();
        assertThat(normalized.minimumRequirements()).containsExactly(Map.entry("anc", "required"));
        assertThat(normalized.maxBudget()).isEqualByComparingTo("200000");
        assertThat(normalized.compatibility()).isEqualTo("Android");
        assertThat(List.of(normalized.searchConsent(), normalized.collectionConsent(), normalized.aiConsent(), normalized.sensitiveDataAcknowledged()))
                .containsOnly(true);
        assertThat(normalized.templateVersion()).isEqualTo("intake-v2");
        assertThat(original.uses()).containsExactly("음악", "출퇴근", "음악", "게임");
        assertThat(request("intake-v1", "출퇴근", null, null, true, true, true, true).normalized(template).uses()).containsExactly("출퇴근");
    }

    static Stream<Arguments> consents() {
        var external = "intake-v2";
        var catalog = CatalogProperties.TEMPLATE;
        return Stream.of(
                Arguments.of(external, true, true, true, true, true),
                Arguments.of(external, false, true, true, true, false),
                Arguments.of(external, true, false, true, true, false),
                Arguments.of(external, true, true, false, true, false),
                Arguments.of(external, true, true, true, false, false),
                Arguments.of(external, true, true, true, null, false),
                Arguments.of(external, null, true, true, true, false),
                Arguments.of(catalog, false, false, false, false, true),
                Arguments.of(catalog, true, false, false, false, false),
                Arguments.of(catalog, false, true, false, false, false),
                Arguments.of(catalog, false, false, true, false, false),
                Arguments.of(catalog, null, false, false, false, false),
                Arguments.of(catalog, true, true, true, true, false));
    }

    @ParameterizedTest @MethodSource("consents")
    void consentRulesDifferByRouteAndNeverTreatMissingAsGranted(String version, Boolean search, Boolean collection, Boolean ai,
                                                               Boolean sensitive, boolean valid) {
        assertThat(request(version, null, List.of(), null, search, collection, ai, sensitive).isConsentsValid()).isEqualTo(valid);
    }

    @Test void legacyProposedProductConstructorDropsFreeTextReason() {
        var product = new ProposedProduct("Buds A", "https://example.com", "Buds A", "무조건 최고입니다", List.of());
        assertThat(product.toString()).doesNotContain("최고");
        assertThat(new ProposedFact("가격", "1원", "https://example.com", "가격 1원").evidenceId()).isNull();
        assertThat(new ProductFact("가격", "1원", "https://example.com", "가격 1원", null, "UNREVIEWED").normalizationVersion()).isNull();
        var page = new SourcePage("https://example.com", "t", "e", null);
        assertThat(page.officialProduct()).isNull();
        assertThat(page.evidenceBlocks()).isEmpty();
    }
}
