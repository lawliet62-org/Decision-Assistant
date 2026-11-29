package com.decisionassistant.guidance;

/**
 * 제품별 사양 확인 worker의 공통 진입점. web mode에서는 각 worker의 {@code @Scheduled}가,
 * 카탈로그 갱신 job에서는 {@link CatalogRefreshJob}이 같은 {@code refresh()}를 호출한다.
 */
interface CatalogSpecificationRefresh {
    void refresh();
}
