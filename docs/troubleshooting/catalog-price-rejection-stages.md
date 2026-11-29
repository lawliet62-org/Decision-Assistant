# 가격 검증 실패의 거절 단계 진단(2026-11-29)

2026-11-29 개발 DB 정기 갱신에서 가격 검증 실패 9건(앤커 5, 젠하이저 1, 삼성 1, Marshall 2)의 원인을 다시 진단했다. 앤커·젠하이저는 실패 단계 로그가 없었고, 삼성·Marshall MOTIF II는 단계 로그만 있었다. 같은 실패 코드라도 판매처 구조 변경, 기간이 정해진 할인, 실제 품절, 재현되지 않은 수집 차이가 섞여 있었다. 이 문서는 제품별 판단과 다음 진단에 다시 쓸 방법을 기록한다.

## 진단 조건과 한계

- Firecrawl은 호출하지 않았다. 같은 날 같은 상품의 즉시 재호출은 크레딧과 48시간 예약 규칙에 어긋난다.
- 2026-11-29 20:08-20:12 KST에 9개 공개 상품 페이지를 직접 HTTP GET으로 한 번씩 읽었다. 로컬 headless Chrome `--dump-dom`은 앤커 P31i, 젠하이저, 삼성, Marshall 2개의 5개 페이지만 한 번씩 렌더링했다. 앤커 나머지 4개는 직접 HTTP만 확인했다. 원문은 repository 밖 임시 디렉터리에만 두고 진단 후 삭제했다.
- 두 응답을 `inspectCatalogPage`(`CatalogPageInspectionMain`)와 같은 오프라인 경로로 기존 검증기에 넣었다. 실행 시각은 같은 날 18:37-18:40 Firecrawl 수집보다 약 1시간 30분 늦다. 직접 HTTP·로컬 렌더링은 Firecrawl 응답과 같지 않으며, 재현된 단계도 Firecrawl 실패 당시 같은 단계였다는 증거가 아니다.

## 제품별 결과

| 제품 | 재현 단계(직접/렌더링) | 원인 | 분류 | 조치 |
|---|---|---|---|---|
| 앤커 P31i·P41i·리버티 5·리버티 5 프로·에어로클립 | 직접 5개, 렌더링 P31i 모두 PRICE_CONTEXT_MISSING | 모든 Offer의 `priceValidUntil`이 `2026-11-30 00:00`(KST). 할인가 유효 기간이 72시간 안에 끝나 수용하지 않음 | 정상 거절(일시적 판매처 조건) | 검증 조건 유지, 단계 로그 추가 |
| 젠하이저 MOMENTUM TW5 | 직접: 거절, 렌더링: VERIFIED 429,000원 | 미확인 | (c) | 단계 로그 추가 |
| 삼성 갤럭시 버즈4 화이트 | 직접: `DISPLAYED_SKU`, 렌더링: `PUBLIC_PRICE_OR_TOTAL` | 즉시 할인 종료. 혜택가 라벨이 기준가로 바뀌고 할인 0원, 기준가·총액·JSON-LD가 259,000원으로 같음 | (a) | 할인 0원일 때만 기준가 라벨 수용 |
| Marshall MOTIF II A.N.C. | 렌더링: `PURCHASE_AREA regularMatches=1 purchaseAreas=2`(11-29 로그와 동일) | 블랙프라이데이 할인. 구매 영역 하나에 정상가 269,000원(취소선)과 할인가 209,000원이 함께 있음 | 현행 유지(2026-11-29 owner 결정) | 수용 조건 변경 없음, 로그에 개수 추가 |
| Marshall MINOR IV | 렌더링: UNAVAILABLE | JSON-LD `OutOfStock`, 화면 품절·알림받기, 장바구니 없음 | (b) | 비활성화 제안, 재고 단계 로그 추가 |

### 앤커: 기간 종료가 가까운 할인

5개 상품의 직접 HTTP 응답과 P31i 렌더링 응답에서 모든 Offer(색상별 Offer 포함)의 `priceValidUntil`이 `2026-11-30 00:00`였다. 이 필드만 `2026-12-31 00:00`으로 바꾼 사본은 직접 응답 5개와 P31i 렌더링 모두 VERIFIED였으므로, 같은 응답에서 다른 조건은 통과했다. 사이트 메뉴에 `블랙프라이데이` 행사 링크가 있어 행사 할인 종료일로 보이지만, 이는 메뉴 표시에 근거한 추정이며 할인 기간 안내 문구는 확인하지 않았다. 직접 HTTP에서 canonical과 Offer URL은 한글 slug 경로(`/product/<slug>/43/`)였다. 기존 `samePage`는 경로의 상품 번호를 비교하므로 통과했다.

72시간 동안 유지된다는 근거가 없는 할인가를 거절하는 것은 수용 조건대로의 동작이다. 수정하지 않았다. 할인 종료 후 판매처가 새 기간을 게시하는지, 할인 행이 사라지는지는 알 수 없다. 할인가 행 없이 정상가만 표시되면 현재 검증기는 다른 단계에서 거절할 수 있다. 12월 1일 정상 예약의 결과는 `anker_price_check` 단계로 확인한다.

### 삼성: 즉시 할인이 끝난 상태

렌더링 DOM에서 `#bcPriceNm`은 `기준가`, 즉시 할인 `data-discount-amount`는 0, `#bcOrgPrice`·`#bcPrice`·`#bcTotalPrice`·JSON-LD 가격은 모두 259,000원이었다. 카드 혜택 3개는 비활성·미선택·`금액대 미달성`이었다. 라벨만 `혜택가`로 바꾼 사본은 VERIFIED였다. 직접 HTTP는 렌더링 전이라 표시 SKU 단계에서 거절됐다.

검증기는 이미 할인 0원을 허용하고, 그때 행사 기간 검사를 생략하도록 작성돼 있었다. 표시 라벨만 할인 상태를 전제했다. 따라서 `기준가` 라벨은 할인 정확히 0원이고 기준가 = 혜택가 = 총액 = JSON-LD일 때만 수용한다. 할인 금액이 있는데 라벨이 기준가이면 `BASE_LABEL_WITH_DISCOUNT`로 거절한다. hidden input(`#lastPrice`, `#discountAmount`)은 Firecrawl 응답에서 제거될 수 있어 근거로 사용하지 않는다([JBL 사례](jbl-rendered-purchase-evidence.md)). 이 확인은 로컬 Chrome 결과다. 렌더링 결과의 거절 단계는 11-29 Firecrawl 로그의 `PUBLIC_PRICE_OR_TOTAL`과 같았지만, 당시 이 단계는 기준가 표시·혜택가 라벨·혜택가 금액·총액 네 조건을 함께 검사했다. 따라서 Firecrawl 응답에서도 라벨이 유일한 거절 원인이었다는 것은 입증되지 않았다. 이번 수정에서 라벨 불일치는 `PRICE_LABEL`, 금액 불일치는 `PUBLIC_PRICE_OR_TOTAL`로 분리했다. 할인 0원 상태로 수용한 가격의 근거 문구는 `즉시 할인 없는 기준가`로 기록하고, 할인 상태의 기존 문구는 유지한다.

### Marshall MOTIF II: 같은 구매 영역의 정상가와 할인가

`purchaseAreas=2`는 서로 다른 구매 영역 두 개가 아니었다. 하나의 부모 아래에 정상가 `₩ 269,000` 문단, 할인가 `₩ 209,000` 문단, `₩ 209,000 - 장바구니` 버튼이 있었다. JSON-LD 가격은 209,000원(InStock)이고 `priceValidUntil`은 없었다. 페이지에는 `Black Friday` 표시만 있고 할인 기간은 보이지 않았다.

`regularMatches=1`은 이 상품의 가격 영역이 아니라 같은 페이지의 품절 부품 카드(`MOTIF II A.N.C. 이어버드 BLACK`, `정상 가격: ₩ 209,000`)와 우연히 일치한 결과였다. 상품 본문의 `정상 가격` 라벨은 269,000원이다.

2026-11-29 repository owner가 현행 유지(선택지 1)를 결정했다. 할인 기간을 확인할 수 없는 할인가는 수용하지 않으며, 할인이 끝나 정상가 구조로 돌아오면 기존 48시간 정기 예약에서 다시 검증한다. 수용 조건 완화(구매 영역 할인가·버튼·구조화 가격 일치 시 기간 없이 수용)는 채택하지 않았다.

두 문단이 같은 금액이 아니므로 "같은 SKU·같은 금액의 중복 영역" 조건으로 통과시킬 수 없다. 통과시키려면 기간을 확인할 수 없는 할인가를 수용해야 하므로 수용 조건 변경이다. 구현하지 않고 결정 대상으로 보고한다. 로그에는 구매 문단의 부모 수(`purchaseContainers`)와 페이지 전체의 `할인된 가격` 라벨 수(`pageDiscountLabels`)만 추가했다. 이번 렌더링은 `purchaseContainers=1 pageDiscountLabels=2`였다. 두 번째 라벨은 다른 추천 상품의 할인 표시다.

### Marshall MINOR IV: 품절

JSON-LD Offer가 `https://schema.org/OutOfStock`이었고, 화면에는 `품절`과 `알림받기` 버튼만 있었다. 11-17과 11-29 모두 UNAVAILABLE이었다. 일시 품절인지 판매 종료인지는 확인하지 않았다. 판매처 측 상태라 parser 수정 대상이 아니다. 비활성화는 별도 결정으로 제안한다. 이 거절은 구매 영역 대조 전 공통 Offer 검사에서 발생하므로 `marshall_visible_price_check`가 출력되지 않는다. 이제 `marshall_offer_check sku=1006653 stage=UNAVAILABLE availability=OutOfStock`을 기록한다.

### 젠하이저: 재현되지 않음

직접 HTTP에는 `.senn-final-price`가 없다. 판매처 script가 렌더링 후 삽입하기 때문이다. 로컬 렌더링은 기존 검증을 통과해 429,000원이었다. 이번 응답에는 `최대할인가 399,000원(30,000원 할인)` 행과 `MTW 5 런칭 특별할인` 쿠폰 영역이 있었다. 이전 응답과 비교할 기록이 없어 새로 생긴 것인지는 알 수 없다. 판매처 script는 이 행을 최종가 계산에 쓰지 않았고 최종가는 429,000원이었다. 쿠폰 영역은 관찰 사항이며 실패 원인으로 확인되지 않았다. Firecrawl 응답의 렌더링 완료 여부, 수집 시점의 화면 상태 중 무엇이 달랐는지는 알 수 없다. 다음 실패 때 `sennheiser_price_check`의 단계와 `finalPriceAreas`(미렌더링 0, 중복 2 이상)로 구분한다.

## 거절 단계 로그

| 로그 | 대상 | 기록 항목 |
|---|---|---|
| `anker_price_check product_no=<43·45·40·154·91> stage=<단계>` | 앤커 5개 | 고정 상품 번호, 첫 거절 단계 |
| `sennheiser_price_check product_no=731 stage=<단계> [finalPriceAreas·buyButtons=<개수>]` | 젠하이저 | 단계, 최종가·구매 버튼 영역 수 |
| `marshall_visible_price_check ... purchaseContainers=<n> pageDiscountLabels=<n>` | MOTIF II·MINOR IV | 기존 항목에 개수 2개 추가 |
| `marshall_offer_check sku=<등록 SKU 또는 OTHER> stage=UNAVAILABLE availability=<schema.org 값 또는 OTHER>` | Marshall 공통 Offer | 고정 재고 값 |
| `samsung_buds4_price_check stage=PRICE_LABEL·BASE_LABEL_WITH_DISCOUNT` | 삼성 | 새 거절 단계 |

모두 첫 거절 단계만 기록하며 이후 조건이 정상이라는 뜻은 아니다. 원문, 상품명, 옵션명, 가격, 임의 문자열은 기록하지 않는다. 단계 로그가 없다는 사실로 원인을 추정하지 않는다.

## 재사용할 진단 방법

1. 같은 상품을 직접 HTTP와 로컬 headless 렌더링으로 한 번씩 읽어 `inspectCatalogPage` 경로에 넣는다. 둘의 결과가 다르면 렌더링 의존 요소(삼성 가격 영역, 젠하이저 최종가)를 먼저 의심한다. 둘 다 Firecrawl 응답의 대체가 아니다.
2. 재현되면 의심 필드 하나만 바꾼 임시 사본을 다시 검사한다(진단 전용). 앤커의 `priceValidUntil`, 삼성의 `#bcPriceNm`처럼 한 필드만으로 통과하면 그 필드를 유일한 차이로 본다. 이 사본은 진단용이다. 수정 근거는 실제 구조의 의미(할인 기간, 할인 0원)여야 하며 fixture 통과가 근거가 되어서는 안 된다.
3. 같은 실패 코드가 여러 상품에서 동시에 나면 판매처 공통 행사부터 확인한다. 이번 앤커 5개와 Marshall MOTIF II는 같은 블랙프라이데이 기간에 실패했지만 원인은 달랐다. 앤커는 기간 경계, Marshall은 할인 표시 구조였다.
4. 개수 로그의 일치 항목은 페이지의 다른 상품 카드일 수 있다. MOTIF II의 `regularMatches=1`처럼 개수가 맞아도 대상 상품 영역인지 따로 확인한다.

## 남은 불확실성

- 직접 HTTP·로컬 렌더링 결과를 Firecrawl 응답과 대조하지 않았다. 다음 정상 예약(2026-12-01 18:37 KST 이후)의 단계 로그로 확인한다.
- 앤커·삼성·Marshall의 할인 종료 후 페이지 구조는 관측하지 않았다.
- 젠하이저 실패 원인은 미확인이다.
- MOTIF II의 정상 가격 영역 대조가 페이지 전체에서 일치 항목을 찾는 점은 다른 상품 카드와의 우연한 일치를 허용한다. 이번 수정 범위 밖이다.
