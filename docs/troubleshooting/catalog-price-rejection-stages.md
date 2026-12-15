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

72시간 동안 유지된다는 근거가 없는 할인가를 거절하는 것은 수용 조건대로의 동작이다. 수정하지 않았다. 할인 종료 후 판매처가 새 기간을 게시하는지, 할인 행이 사라지는지는 알 수 없다. 할인가 행 없이 정상가만 표시되면 현재 검증기는 다른 단계에서 거절할 수 있다. 2026-11-30 운영 job으로 전환하면서 개발 DB 정기 갱신을 멈췄으므로([Cloud Run 문서 7단계](../../deploy/cloudrun/README.md#운영-절차운영자-human-승인-뒤), 운영자 보고), 결과는 운영 job의 `anker_price_check` 단계 로그로 확인한다. 2026-11-30 운영 실행에서는 앤커 5개 중 리버티 5 프로(154)만 `CANONICAL`에서 실패했고, 2026-12-02 실행에서는 5개 모두 `DISPLAYED_REGULAR_PRICE`에서 실패했다. 기간 경계가 아니라 JSON-LD 가격의 의미가 바뀐 것으로 보인다([아래](#운영-job-단계-로그2026-11-30-2026-12-02)).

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

## 2026-11-30 운영 job 실패 3건의 정적 확인

2026-11-30 운영 카탈로그 갱신 job의 첫 수동 실행(execution `decision-assistant-catalog-refresh-7jdt4`, 13:08-13:12 UTC)에서 Marshall MOTIF II A.N.C., 앤커 리버티 5 프로(상품 154), 젠하이저 MOMENTUM TW5가 `PRICE_CONTEXT_MISSING`이었다([실행 기록](../../deploy/cloudrun/README.md#카탈로그-갱신-job)). 아래는 단계 로그를 조회하기 전인 2026-12-02에 코드와 저장소 기록으로 확인한 사실과, 그 사실에서 계산한 값이다. 원인 판단은 포함하지 않는다. 이후 조회한 단계 로그는 [다음 절](#운영-job-단계-로그2026-11-30-2026-12-02)에 있다.

- **코드 동일성.** 운영 job image는 `860f019`(v0.2.5)의 build다(Cloud Run 문서 3단계 관찰). 단계 로그를 추가한 PR #128(`2bca784`)은 그 조상이다. `860f019`와 2026-12-02의 `origin/main`(`f7cf64d`) 사이에 `backend/` 변경은 없다. 따라서 11-30 실행은 이 문서의 단계 로그를 출력하는 코드였다.
- **거절 위치.** 세 제품의 `PRICE_CONTEXT_MISSING`은 각 검증기의 거절에서만 생긴다. 앤커는 `AnkerProductVerifier`, 젠하이저는 `SennheiserProductVerifier`, Marshall은 `VisiblePrice`의 공통 대조다. 그 앞 단계의 실패는 다른 결과 코드(`CANONICAL_URL_MISMATCH`, `UNAVAILABLE`, `IDENTITY_INVALID` 등)로 끝나고, 수집 예외는 `COLLECTION_FAILED`가 된다. 앤커와 젠하이저 검증기는 모든 거절 경로에서 단계 로그를 남긴다.
- **시간대·locale.** 앤커의 `priceValidUntil`(`uuuu-MM-dd HH:mm`)은 `Asia/Seoul`로 명시 해석하고, 수집 직후 시각(`Instant`)에 72시간을 더한 값과 비교한다. 세 검증기에는 JVM(Java Virtual Machine) 기본 시간대나 locale에 따라 결과가 달라지는 코드가 없다. Marshall 금액 형식은 `Locale.US`로 고정했고, 앤커 기간 pattern은 숫자만 쓴다. 따라서 Cloud Run container(UTC)와 개발 PC(KST)의 차이로 판정이 달라지지 않는다. 같은 비교식과 금액 형식을 시간대·locale 5개 조합으로 단독 실행한 결과도 모두 같았다(2026-12-02 진단 실험, 저장소 밖).
- **앤커 기간 경계(계산).** 13:08-13:12 UTC에 수집한 응답이 통과하려면 모든 색상 Offer의 `priceValidUntil`이 KST 2026-12-03 22:08-22:12(수집 시각에 따라 다름) 이후여야 한다. 11-29에 관측한 `2026-11-30 00:00`이 그대로였다면 `PRICE_VALID_UNTIL`에서 거절된다. 같은 실행에서 통과한 앤커 43·45·40·91은 이 조건을 만족하는 기간이었다. 각 값은 확인하지 않았다.
- **상품 154의 기록.** 154는 43·45·40과 같은 검증 메서드를 쓰고 상품명·색상 상수만 다르다. 실제 Firecrawl 응답으로 2026-11-03([기록](../evaluations/catalog-2026-10-29/README.md)), 11-13, 11-17([기록](../evaluations/catalog-refresh-2026-11-17/README.md)의 실행 전후 DB 사본)에 VERIFIED였다. 11-29 직접 HTTP 응답은 `priceValidUntil`만 바꾼 사본이 통과했다([위](#앤커-기간-종료가-가까운-할인)). PR #128은 이 메서드의 판정을 바꾸지 않았다(로그 추가와 같은 거절의 단계 분리).
- **수집 경로.** 가격은 Firecrawl `/scrape`로만 수집한다. 운영에서 CT06 직접 수집은 꺼져 있다. 따라서 판매처가 보는 요청 출발지는 Cloud Run이 아니라 Firecrawl이다. 요청 옵션은 코드에 고정돼 있고(`maxAge: 0`, `storeInCache: false`, `onlyMainContent: true`, `rawHtml`), 세 상품에는 `location`·`proxy`·`waitFor`·`actions`가 없다. job template과 profile 설정에는 이 값의 덮어쓰기가 없다. 개발과 운영은 같은 Firecrawl 계정을 쓴다([ADR 0026](../decisions/0026-catalog-refresh-job-and-claude-provider.md) 배경, human 제공 정보). 개발 PC `backend/.env`의 덮어쓰기 여부는 확인하지 않았다.
- **Marshall 단계 로그의 범위.** 로그의 의미(전용 대조가 통과하지 못했을 때 기록되고, 이후 공통 검증이 통과하면 최종 결과는 VERIFIED일 수 있음)는 [카탈로그 갱신 불변식](catalog-refresh-invariants.md#부분-실패의-세부-원인을-소급-추정하지-않기)을 따른다. 전용 대조는 페이지 title·h1·og:title 중 하나에 `MOTIF II A.N.C.`가 있을 때만 실행된다. canonical 불일치는 그보다 앞에서 `CANONICAL_URL_MISMATCH`로 끝나므로 여기에 해당하지 않는다. 이름 확인에 실패하면 단계 로그 없이 공통 대조로 넘어간다. 공통 대조는 schema.org `Product` microdata 영역의 행만 읽는다. 결과는 그 영역의 내용에 따라 `PRICE_CONTEXT_MISSING`, `CONDITIONAL_PRICE`, VERIFIED 중 하나다. Marshall 페이지에 그 영역이 있는지는 확인하지 않았다. 2026-11-29 개발 실행에서는 단계 로그가 나왔으므로, 그 응답은 이름 확인을 통과했다.
- **다음 시도(계산).** 다음 시도 시각은 제품을 고른 시각에 48시간을 더한 값이다. 세 제품은 2026-12-02 13:08-13:12 UTC부터 기한이 된다. 예약 일정은 `45 */6 * * *`, `Etc/UTC`(운영자 보고)이고 job mode에는 별도 예약 작업이 없다. 따라서 첫 기회는 2026-12-02 18:45 UTC(12-03 03:45 KST) 실행이다. 실제로 그 사이 예약 실행 8번은 모두 `price_attempted=0`이었고, 18:45 실행에서 11-30에 시도한 활성 제품 23개가 모두 다시 시도됐다(관찰).
- **조회식.** 11-30 당시 [Cloud Run 문서 5단계](../../deploy/cloudrun/README.md#운영-절차운영자-human-승인-뒤)의 조회식에는 단계 로그 키워드가 없었고 기간도 `--freshness 1d`였다. 2026-12-02에 키워드와 기간 지정 방법을 보완했다. 단계 줄이 보이지 않으면 원인을 추정하기 전에 조회 기간·`--limit`·payload 형식부터 확인한다.

## 운영 job 단계 로그(2026-11-30, 2026-12-02)

2026-12-02와 12-03에 두 실행의 로그를 [Cloud Run 문서 5단계](../../deploy/cloudrun/README.md#운영-절차운영자-human-승인-뒤)의 timestamp 조건 조회로 읽었다. 12-02 실행 전체 로그(72줄)에서 각 단계 줄은 같은 제품의 `catalog_refresh … outcome=` 줄 바로 앞에 있었다.

| 항목 | 2026-11-30 13:08 UTC(`7jdt4`, 수동) | 2026-12-02 18:45 UTC(`55nc7`, 예약) |
|---|---|---|
| 요약 | `price_attempted=23 price_verified=20 price_failed=3` | `price_attempted=23 price_verified=15 price_failed=8` |
| 앤커 154 | `stage=CANONICAL` | `stage=DISPLAYED_REGULAR_PRICE` |
| 앤커 45·40·43·91 | VERIFIED | 모두 `stage=DISPLAYED_REGULAR_PRICE` |
| 젠하이저 731 | `stage=CANONICAL` | `stage=CANONICAL` |
| Marshall MOTIF II | `stage=PURCHASE_AREA regularMatches=1 purchaseAreas=2 purchaseContainers=1 pageDiscountLabels=2` | 같은 단계·같은 개수 |
| 삼성 버즈4 | VERIFIED | `samsung_buds4_price_check stage=PROMOTION_HORIZON` |

실패한 8개는 모두 `PRICE_CONTEXT_MISSING`이고, `CatalogProduct.rejected()`에 따라 신규 추천에서 빠진다. 앤커 제품은 전부 빠진 상태다.

### 앤커: JSON-LD 가격이 할인가로 바뀜

조치 전 `DISPLAYED_REGULAR_PRICE`는 JSON-LD Offer의 `price`가 화면 정상가(`#span_product_price_text`)와 다를 때의 거절이었다. 2026-12-03에 5개 상품 페이지를 직접 HTTP로 한 번씩 읽었더니, 모두 JSON-LD `price`가 화면 할인가(`#span_optimum_discount_price`)와 같았다(예: 45는 JSON-LD 129900, 정상가 159,990원, 할인가 129,900원). `priceValidUntil`은 `2026-12-31 00:00`이었다. `AnkerProductVerifierTest`와 `AnkerP41iVerifierTest`(91)의 기본 fixture는 JSON-LD `price`를 정상가로 둔다(조치 뒤 새 구조 fixture를 추가했다). 11-30에 4개 제품이 같은 검증을 통과했으므로, 그 뒤 판매처가 JSON-LD 가격의 의미를 바꾼 것으로 판단한다(변경 시점은 관측하지 않아 추정). 직접 응답은 Firecrawl 응답과 같지 않지만, 거절 단계와 직접 응답의 불일치가 정확히 맞는다.

검증기를 새 구조에 맞추는 것은 어떤 가격을 정상가·할인가의 근거로 인정할지 바꾸는 수용 조건 변경이므로 #151에 결정 대상으로 등록했다. 2026-12-04 owner가 기존 구조와 새 구조를 모두 수용하기로 결정했다.

**관측 값(2026-12-05 13:50 UTC, 직접 HTTP로 1회씩).** 원문은 repository 밖 임시 디렉터리에만 두고 확인 후 삭제했다.

| 항목 | 상품 45(색상 4개) | 상품 91(P41i, 단일) |
|---|---|---|
| JSON-LD Offer `price` | 4개 모두 129900 | 69900 |
| `priceValidUntil`, availability | 모두 `2026-12-31 00:00`, InStock | `2026-12-31 00:00`, InStock |
| 화면 정상가(`#span_product_price_text`, 행 이름 "판매가") | 159,990원 | 129,990원 |
| 화면 할인가(`#span_optimum_discount_price`) | 129,900원, 행 문구 "할인가 129,900원"(조건 문구 없음) | 69,900원, 행 문구 "할인가 69,900원" |
| `var product_sale_price` | 129900 | 69900 |
| `option_stock_data`의 `option_price` | 4개 색상 모두 159990(= 화면 정상가) | 없음 |

**조치(상태: 조치함, 운영 확인 전).** `AnkerProductVerifier`와 `AnkerP41iVerifier`는 JSON-LD 가격, 화면 정상가, 화면 할인가를 따로 읽고 다음처럼 판정한다.

- JSON-LD 가격 = 화면 정상가이면 기존 구조, JSON-LD 가격 = 화면 할인가이면 새 구조로 수용한다. 둘 다 아니면 `DISPLAYED_REGULAR_PRICE`로 거절한다. 단계 이름은 유지하며, 이 변경이 배포된 뒤 이 단계는 "JSON-LD 가격이 화면 정상가도 화면 할인가도 아님"을 뜻한다. 그 전에는 "JSON-LD 가격이 화면 정상가와 다름"이었다.
- 화면 할인가 ≤ 화면 정상가 검사(`DISPLAYED_SALE_PRICE`)는 JSON-LD가 아니라 화면 정상가와 비교한다. JSON-LD와 비교하면 새 구조에서 항상 참이 되기 때문이다.
- 색상 상품의 `option_price`는 두 구조 모두 화면 정상가 하나와 대조하고 모든 색상이 같아야 한다(관측 값). 정상가와 할인가 중 하나를 허용하는 방식은 쓰지 않았다. 색상별 JSON-LD 가격은 이전처럼 하나여야 한다(`OFFER_PRICE_AMBIGUOUS`).
- `priceValidUntil` 필수·72시간 조건, 할인가 행의 조건 문구 거절, 페이지 할인가 변수 = 화면 할인가, 재고·판매 상태 검사는 두 구조에 똑같이 적용한다. 저장 가격은 이전처럼 화면 할인가다.
- 위 두 원문을 `inspectCatalogPage`와 같은 오프라인 경로로 수정한 검증기에 넣어 45는 VERIFIED 129900원, 91은 VERIFIED 69900원을 확인했다. 최종 확인은 배포 뒤 운영 job의 `anker_price_check` 단계 로그다. 이 로그는 거절할 때만 남으므로, 앤커 5개 상품을 시도한 실행에서 이 로그가 없어야 한다.

관측된 `priceValidUntil`이 `2026-12-31 00:00`(KST) 그대로라면 72시간 조건 때문에 2026-12-28 00:00 KST 이후 수집부터 다시 `PRICE_VALID_UNTIL`로 거절된다. 판매처가 기간을 갱신하는지는 알 수 없다.

**잔여 위험.**

1. 기존 구조 분기를 남겼으므로 "JSON-LD = 화면 정상가, 화면 할인가 < 화면 정상가"인 페이지가 기존 구조인지, 새 구조에서 JSON-LD만 갱신되지 않은 부분 갱신인지 구분하지 못한다. 2026-12-02 이후 이 조합은 관측된 적 없다.
2. 새 구조에서 `priceValidUntil`을 할인가의 유효 기간으로 보는 것은 schema.org Offer의 `price`·`priceValidUntil` 의미에 근거한 해석이다. 판매처가 이 의미를 밝힌 것은 아니다.
3. 할인이 끝나 할인가 행이 사라지면 두 구조 모두 `PURCHASE_AREA`로 거절한다. 이번 변경 전부터 있던 한계다.
4. 상품 91(P41i)은 `option_price`가 없어, 새 구조에서는 화면 정상가를 교차 확인할 다른 출처가 없다. 저장 가격(할인가)은 JSON-LD와 페이지 할인가 변수로 교차 확인되므로, 약해지는 것은 할인가 ≤ 정상가 검사뿐이다.

154의 11-30 `CANONICAL` 거절은 12-02에 재현되지 않았다(canonical을 통과해 뒤 단계에서 거절). 원인은 설명하지 못했다. 같은 날 직접 HTTP에서 canonical은 1개였다.

### 젠하이저: 두 번 연속 canonical 거절

`SennheiserProductVerifier`는 `link[rel=canonical]`이 정확히 1개가 아니면 `CANONICAL`로 거절한다. 두 실행 모두 이 단계였고, 2026-12-02 12:13 UTC의 직접 HTTP 응답에는 canonical이 1개(한글 slug 경로)였다. 11-29 개발 실행까지 포함하면 Firecrawl 수집에서 세 번 연속 실패했으므로, 일시적 수집 차이가 아니라 Firecrawl 응답과 직접 응답이 계속 다른 상태로 보인다(추정). Firecrawl 응답의 canonical 개수는 로그에 없어 확인하지 못했다. 11-29 로컬 렌더링은 VERIFIED였다([위](#젠하이저-재현되지-않음)).

### 삼성: 행사 기간 확인 실패

`PROMOTION_HORIZON`은 즉시 할인이 0원보다 크고, 페이지 본문의 `기간 : YYYY.MM.DD ~ YYYY.MM.DD` 문구에서 서로 다른 기간이 하나가 아니거나, 날짜를 해석하지 못하거나, 그 기간이 수집 시각부터 72시간을 덮지 못할 때의 거절이다. 직접 HTTP 응답에는 그 문구와 할인 금액 속성이 모두 없었다(렌더링 전). 그래서 둘 중 어느 조건이 실패했는지는 확인하지 못했다. 11-29의 할인 종료 상태와 달리 할인이 다시 생긴 것은 단계로 확인된다.

### Marshall MOTIF II: 변화 없음

단계와 `regularMatches=1 purchaseAreas=2`는 11-29 개발 실행(Firecrawl)과 같다. 네 개수 모두는 11-30·12-02 운영 실행에서 같고, 나중에 추가한 두 개수(`purchaseContainers=1 pageDiscountLabels=2`)는 11-29 로컬 렌더링 값과 같다. 2026-11-29 owner 결정(현행 유지)에 따른 예상된 거절이다.

### 다음 시도(계산)

다음 시도 시각은 각 제품을 고른 시각(`refreshOne`의 `Instant.now()`)에 48시간을 더한 값이다. 2026-12-02 실행은 18:45:52 UTC에 기동을 마치고 18:48:55까지 제품을 골랐으므로, 기한은 2026-12-04 18:45-18:49 UTC다. 12-04 18:45 실행도 기동에 약 45초가 걸리므로 제품을 고르는 시각이 기한과 초 단위로 겹친다. 어느 제품이 12-04 18:45 실행과 12-05 00:45 실행 중 어디서 시도될지는 정할 수 없다.

## 거절 단계 로그

| 로그 | 대상 | 기록 항목 |
|---|---|---|
| `anker_price_check product_no=<43·45·40·154·91> stage=<단계>` | 앤커 5개 | 고정 상품 번호, 첫 거절 단계. `DISPLAYED_REGULAR_PRICE`는 #151 변경 배포 뒤 JSON-LD 가격이 화면 정상가도 화면 할인가도 아니라는 뜻이다([위](#앤커-json-ld-가격이-할인가로-바뀜)) |
| `sennheiser_price_check product_no=731 stage=<단계> [finalPriceAreas·buyButtons=<개수>]` | 젠하이저 | 단계, 최종가·구매 버튼 영역 수 |
| `marshall_visible_price_check ... purchaseContainers=<n> pageDiscountLabels=<n>` | MOTIF II·MINOR IV | 기존 항목에 개수 2개 추가 |
| `marshall_offer_check sku=<등록 SKU 또는 OTHER> stage=UNAVAILABLE availability=<schema.org 값 또는 OTHER>` | Marshall 공통 Offer | 고정 재고 값 |
| `samsung_buds4_price_check stage=PRICE_LABEL·BASE_LABEL_WITH_DISCOUNT` | 삼성 | 새 거절 단계 |
| `jbl_tunebeam2_price_check stage=PURCHASE_BUTTON_HIDDEN signal=<신호> depth=<n> scope=<위치>` | JBL | 숨김 신호, 버튼에서 위로 몇 단계인지, 구매 영역 기준 위치([아래](#숨겨진-구매-버튼-거절2026-12-04)) |
| `sony_c710n_price_check stage=PURCHASE_LINK_HIDDEN signal=<신호> depth=<n> scope=<위치>` | Sony | 같은 항목 |

모두 첫 거절 단계만 기록하며 이후 조건이 정상이라는 뜻은 아니다. 원문, 상품명, 옵션명, 가격, 임의 문자열은 기록하지 않는다. 단계 로그가 없다는 사실로 원인을 추정하지 않는다.

## 숨겨진 구매 버튼 거절(2026-12-04)

2026-12-04 repository owner가 JBL·Sony 가격 검증에서 구매 버튼·링크가 숨겨져 있으면 가격을 수용하지 않도록 결정했다(수용 조건 변경). 이전에는 JBL이 버튼 자신의 class·inline style만, Sony가 링크의 class·문구·`disabled`·`aria-disabled`만 봤다. 상위 요소가 숨겨져 있거나 Sony 링크 자신에 `display:none`이 있어도 통과했다.

- **판정 범위.** 버튼·링크에서 문서 root까지 올라가며 `hidden` 속성(`HIDDEN_ATTRIBUTE`), `disabled` 속성(`DISABLED`), `aria-disabled="true"`(`ARIA_DISABLED`), inline style `display: none`(`DISPLAY_NONE`), `visibility: hidden`·`collapse`(`VISIBILITY_HIDDEN`)를 찾는다. inline style은 선언 단위로 읽으므로 `backface-visibility: hidden`, `--cta-display: none`은 신호가 아니다. `visibility`는 버튼에서 가장 가까운 선언으로 판정하므로, 더 가까운 요소가 `visible`이면 그 위의 `hidden`으로 거절하지 않는다. `inherit`·`unset`·`revert` 계열 값은 상위 값을 따르므로 판정을 위로 넘긴다. 한 style 안에 같은 속성이 여러 번 있으면 CSS처럼 `!important` 선언, 그다음 마지막 선언을 쓴다. `display: none`은 어느 상위 요소에 있어도 숨김이다.
- **판정하지 않는 것.** `aria-hidden`, class 이름에 의한 숨김, 외부 stylesheet·`<style>` 규칙에 의한 숨김은 HTML만으로 효과를 판정할 수 없어 보지 않는다. Sony의 선택 옵션(`a.opt_list`)은 닫힌 옵션 목록 안에서 정상 상태에서도 숨겨져 있을 수 있어 적용하지 않는다.
- **로그 값.** `signal`은 처음 찾은 신호, `depth`는 버튼·링크에서 몇 단계 위인지(자신은 0), `scope`는 `SELF`(자신), `INSIDE_REGION`(구매 영역 root보다 아래), `REGION_ROOT`(구매 영역 root 자신), `ABOVE_REGION`(그보다 위)이다. 구매 영역 root는 JBL `#goodsRevampOrderSummary`, Sony `.product_view_about`이다. 버튼 자신의 기존 조건(`disabled`, `soldout` class 등)에 걸리면 기존 단계(`PURCHASE_BUTTON`, `PURCHASE_UNAVAILABLE`)로 먼저 거절한다.
- **근거의 한계.** 두 검증기 테스트 fixture의 상위 구조는 재구성본이며 실제 Firecrawl 응답에서 온 것이 아니다. 실제 응답에서 구매 버튼 상위 요소가 어떤 속성과 inline style을 갖는지는 기록이 없다. 따라서 정상 페이지를 잘못 거절할 가능성을 배제하지 못한다.
- **첫 운영 실행 확인 절차.** 변경 후 첫 운영 실행에서 JBL·Sony가 새 단계로 거절되면, 판매처 품절로 판단하기 전에 `signal`·`depth`·`scope`로 오탐 여부를 먼저 확인한다. `ABOVE_REGION`이나 큰 `depth`는 페이지 공통 layout(접힌 영역, 모달 틀 등)의 숨김일 수 있어 오탐 가능성이 높다. `SELF`이거나 구매 영역 안의 가까운 요소이면 실제 비활성 상태일 가능성이 높다. 이 구분은 관측이 아니라 페이지 구조에서 추론한 기준이다. 같은 시각 화면에서 구매 버튼이 보이고 동작하는데 거절됐다면 오탐으로 보고 수용 조건을 다시 결정 대상으로 올린다.

## 재사용할 진단 방법

1. 같은 상품을 직접 HTTP와 로컬 headless 렌더링으로 한 번씩 읽어 `inspectCatalogPage` 경로에 넣는다. 둘의 결과가 다르면 렌더링 의존 요소(삼성 가격 영역, 젠하이저 최종가)를 먼저 의심한다. 둘 다 Firecrawl 응답의 대체가 아니다.
2. 재현되면 의심 필드 하나만 바꾼 임시 사본을 다시 검사한다(진단 전용). 앤커의 `priceValidUntil`, 삼성의 `#bcPriceNm`처럼 한 필드만으로 통과하면 그 필드를 유일한 차이로 본다. 이 사본은 진단용이다. 수정 근거는 실제 구조의 의미(할인 기간, 할인 0원)여야 하며 fixture 통과가 근거가 되어서는 안 된다.
3. 같은 실패 코드가 여러 상품에서 동시에 나면 판매처 공통 행사부터 확인한다. 이번 앤커 5개와 Marshall MOTIF II는 같은 블랙프라이데이 기간에 실패했지만 원인은 달랐다. 앤커는 기간 경계, Marshall은 할인 표시 구조였다. 같은 판매처의 여러 상품이 같은 단계에서 한꺼번에 실패하면 판매처 구조 변경을 먼저 본다. 2026-12-02 앤커 5개는 모두 `DISPLAYED_REGULAR_PRICE`였고, 구조화 가격의 의미가 바뀐 경우였다.
4. 개수 로그의 일치 항목은 페이지의 다른 상품 카드일 수 있다. MOTIF II의 `regularMatches=1`처럼 개수가 맞아도 대상 상품 영역인지 따로 확인한다.

## 남은 불확실성

- 직접 HTTP·로컬 렌더링 결과를 Firecrawl 응답과 대조하지 않았다. 개발 DB 정기 갱신은 2026-11-30에 멈췄으므로 운영 job의 단계 로그로 확인한다.
- Marshall의 할인 종료 후 페이지 구조는 관측하지 않았다. 앤커는 할인 기간이 바뀐 뒤 JSON-LD 가격의 의미가 바뀌었고(#151), 삼성은 할인이 다시 생겼다.
- 젠하이저의 canonical 거절 원인은 미확인이다. Firecrawl 응답의 canonical 개수를 알 수 없다.
- 삼성 `PROMOTION_HORIZON`이 기간 문구 개수와 기간 범위 중 어느 조건에서 났는지는 미확인이다.
- 앤커 154의 2026-11-30 `CANONICAL` 거절은 재현되지 않았고 원인도 미확인이다.
- MOTIF II의 정상 가격 영역 대조가 페이지 전체에서 일치 항목을 찾는 점은 다른 상품 카드와의 우연한 일치를 허용한다. 이번 수정 범위 밖이다. MOTIF II는 기록된 시도 기준 11-17, 11-29, 11-30, 12-02 네 번 연속 `PRICE_CONTEXT_MISSING`이었다.
