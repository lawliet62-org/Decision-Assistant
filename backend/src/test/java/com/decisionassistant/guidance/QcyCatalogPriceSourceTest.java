package com.decisionassistant.guidance;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class QcyCatalogPriceSourceTest {
    @ParameterizedTest @ValueSource(strings = {
            "http://qcystore.co.kr/product/detail.html?product_no=994",
            "https://qcystore.co.kr/product/detail.html?product_no=994&other=1",
            "https://evil.example/",
            "https://qcystore.co.kr/product/detail.html?product_no=990"})
    void onlyTheReviewedPilotAddressIsSupportedAndOthersAreRejectedBeforeNetwork(String url) {
        assertThat(QcyCatalogPriceSource.supports(QcyCatalogPriceSource.URL)).isTrue();
        assertThat(QcyCatalogPriceSource.supports(url)).isFalse();
        assertThatThrownBy(() -> new QcyCatalogPriceSource().fetch(url))
                .isInstanceOf(IllegalArgumentException.class).hasMessage("UNREGISTERED_DIRECT_SOURCE");
    }
}
