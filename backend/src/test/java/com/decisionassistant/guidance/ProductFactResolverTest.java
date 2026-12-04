package com.decisionassistant.guidance;

import com.decisionassistant.decision.Decision;
import com.decisionassistant.decision.DecisionTypes;
import com.decisionassistant.template.DecisionTemplateFactory;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static com.decisionassistant.guidance.DiscoveryContracts.ProductFact;
import static org.assertj.core.api.Assertions.assertThat;

class ProductFactResolverTest {
    private static final Instant FETCHED = Instant.parse("2026-12-01T00:00:00Z");

    private final Decision decision = new Decision(UUID.randomUUID(), "노트북", DecisionTypes.TemplateKey.LAPTOP, "laptop-v2", FETCHED);
    {
        new DecisionTemplateFactory().apply(decision);
    }

    private com.decisionassistant.decision.Criterion criterion(String name) {
        return decision.criteria().stream().filter(item -> item.name().equals(name)).findFirst().orElseThrow();
    }

    @Test void userValueFillsAMissingFactUsingTheStorageAliasAndCarriesItsVerificationStatus() {
        var option = decision.addOption(null, "Laptop A", null, null, null);
        var storage = criterion("스토리지");
        var value = decision.addValue(null, option.id(), storage.id(), new BigDecimal("512.00"), null,
                DecisionTypes.ValueCertainty.ESTIMATED, "https://example.com/manual", "메모");
        var resolved = ProductFactResolver.resolve(decision, option.id(), List.of(), FETCHED);
        assertThat(resolved).singleElement().satisfies(fact -> {
            assertThat(fact.name()).isEqualTo("저장공간");
            assertThat(fact.value()).isEqualTo("512 " + storage.unit());
            assertThat(fact.sourceUrl()).isEqualTo("https://example.com/manual");
            assertThat(fact.quote()).isEqualTo("메모");
            assertThat(fact.fetchedAt()).isEqualTo(FETCHED);
            assertThat(fact.verificationStatus()).isEqualTo(value.verificationStatus().name());
        });
    }

    @Test void valuesOfOtherOptionsOrWithoutNumbersAreIgnored() {
        var option = decision.addOption(null, "Laptop A", null, null, null);
        var other = decision.addOption(null, "Laptop B", null, null, null);
        var storage = criterion("스토리지");
        decision.addValue(null, other.id(), storage.id(), BigDecimal.valueOf(2000), null, DecisionTypes.ValueCertainty.CONFIRMED, null, null);
        decision.addValue(null, option.id(), storage.id(), null, null, DecisionTypes.ValueCertainty.CONFIRMED, null, null);
        var extracted = List.of(new ProductFact("저장공간", "256GB", "https://example.com/spec", "SSD 256GB", FETCHED, "UNREVIEWED"));
        assertThat(ProductFactResolver.resolve(decision, option.id(), extracted, FETCHED)).isEqualTo(extracted);
    }

    @Test void resultIsImmutable() {
        var option = decision.addOption(null, "Laptop A", null, null, null);
        var resolved = ProductFactResolver.resolve(decision, option.id(), new java.util.ArrayList<>(), FETCHED);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> resolved.add(null)).isInstanceOf(UnsupportedOperationException.class);
    }
}
