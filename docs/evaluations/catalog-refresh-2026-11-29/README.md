# 정기 카탈로그 갱신(2026-11-29)

2026-11-29, main `a2a8632`의 기존 수집·검증·저장 코드로 개발 카탈로그의 가격과 사양을 한 번씩 재조회했다. **가격은 25회 시도 중 15회 VERIFIED**, **사양은 25개 제품 중 24개 제품 37개 항목 VERIFIED**였다. 신규 제품·판매처는 추가하지 않았고 Jabra 보류를 유지한다. manifest는 QCY T13 Pro 호환성 재검증과 QCY HT10 Hi-Res 비활성화 두 건만 바꿨다.

## 실행 범위와 비용

개발 PostgreSQL(`backend-postgres-1`)은 정지 상태였고 기존 컨테이너·볼륨을 그대로 시작했다. 실행 전 `BEGIN READ ONLY`로 Flyway version 24, 활성 25개, UTC 11월 예약 104회, 다른 연결 0개를 확인했다. 11월 17일 이후 관측은 0건이었고 가격 25개(11-19 도래)와 사양 25개(11-20 도래) 예약이 모두 도래해 있었다. 실행 전 72시간 안의 유효 가격은 0개였다. 과거 `price_status=VERIFIED` 21행은 모두 11월 17일 관측이다.

`62a58b1..a2a8632` 사이 migration은 V27-V30이며 모두 결정·기억 테이블만 바꾼다. catalog 관련 클래스의 변경은 job mode 조건, Sony·Marshall 진단 로그뿐이고 `CatalogProduct` entity는 바뀌지 않았다. 실행 코드에는 `sony_c710n_option_list`(`SonyC710nVerifier.java:70`)와 `marshall_visible_price_check`(`VisiblePrice.java:80`)가 있었다.

11-17과 같은 방식으로 `CatalogProduct` JPA만 관리하는 일회성 실행기에서 기존 `CatalogRefreshWorker`와 24개 `*SpecificationRefreshWorker`를 호출했다. `hibernate.hbm2ddl.auto=validate`, Flyway 비활성, 결정 정리·예약 스케줄러 미등록 상태였다. 실행 전에 로컬 stub으로 Firecrawl 요청·JSON 변환 경로를, 읽기 전용 조회로 JSONB 읽기 경로를 확인했다. 가격 실행은 `refreshNext()`를 한 건씩 호출하고 provider 인증·한도 오류가 나면 멈추도록 했지만 해당 오류는 없었다. Firecrawl 키는 기존 Secret Manager(dev project, version 1)에서 JVM 메모리로만 읽었다. 실행기 source·인자 파일·digest는 repository 밖 임시 디렉터리에만 두었고 끝난 뒤 제거했다.

| 항목 | 실행 결과 |
|---|---:|
| 개발 DB 월 예약 | 104 → 129 / 700 |
| 신규 가격 관측 | 25건 |
| VERIFIED / 검증 실패 | 15 / 10 |
| Firecrawl 수집 요청 | 24회 |
| CT06 직접 HTTP | 1회 |
| 공급자 잔여 크레딧 | 957 → 933 (24 소비) |
| 사양 예약 소비(직접 HTTP) | Java 24개 제품 + Sony Node 1개 제품. 출처별 요청 수는 계수하지 않음 |
| OpenAI 호출 | 0회 |
| 연속 두 번째 worker 실행의 추가 호출 | 가격 0회, 사양 0회, Sony `SKIPPED_NOT_DUE` |

공급자 잔여량은 11-17 조회의 970에서 이번 실행 전 957로 13 줄어 있었다. 같은 기간 앱의 월 예약은 104로 변하지 않았으므로 앱 외부의 사용으로 보이지만 사용처는 확인하지 않았다. 크레딧 조회는 `/team/credit-usage`이며 수집 요청이 아니다. 추가 구매·충전은 하지 않았다. [요약](summary.json)을 따른다.

## 가격 결과

| 제품 | 11-17 상태(가격) | 11-29 결과(가격) |
|---|---|---|
| QCY T13 Pro / HT20 / T29 APP / HT16 / T17 APP | VERIFIED | VERIFIED 22,900 / 25,900 / 28,900 / 31,800 / 29,900원 |
| QCY HT08 / HT19 / CT06(직접 HTTP) | VERIFIED | VERIFIED 43,900 / 48,500 / 46,900원 |
| 오디오테크니카 SQ1TW2NC / AC5TW | VERIFIED | VERIFIED 119,000 / 119,000원 |
| BOSE QC 이어버드 아이스 블루 | VERIFIED | VERIFIED 229,000원 |
| Apple AirPods 5 / Pro 3 | VERIFIED | VERIFIED 229,000 / 369,000원 |
| JBL TUNE BEAM 2 | VERIFIED | VERIFIED 99,000원 |
| Sony WF-C710N 글래스 블루 | PRICE_CONTEXT_MISSING(이전 139,000원) | **VERIFIED 129,000원** |
| 앤커 P31i / P41i / 리버티 5 / 리버티 5 프로 / 에어로클립 | VERIFIED | **PRICE_CONTEXT_MISSING** 5개 모두 |
| 젠하이저 MOMENTUM TW5 | VERIFIED | **PRICE_CONTEXT_MISSING** |
| 삼성 갤럭시 버즈4 화이트 | VERIFIED | **PRICE_CONTEXT_MISSING** |
| Marshall MINOR IV | UNAVAILABLE | UNAVAILABLE |
| Marshall MOTIF II A.N.C. | PRICE_CONTEXT_MISSING | PRICE_CONTEXT_MISSING |
| QCY HT10 Hi-Res | PRODUCT_MISSING | PRODUCT_MISSING |

`catalog_price_change` 경고는 없었다. 11-17의 21개 대비 VERIFIED가 15개로 줄었다. Sony가 회복됐지만 앤커 5개, 젠하이저, 삼성이 새로 검증을 통과하지 못했다. 실패 제품은 기존 정책대로 추천 가격에서 제외됐다. 재시도·예약 앞당김·가격 수동 입력은 하지 않았다. 이번 가격 경로는 LLM을 쓰지 않았다.

### 11-17 실패 4건의 진단

- **Sony WF-C710N**: 이번에는 색상 선택 후 snapshot이 기존 검증을 모두 통과해 VERIFIED였다. `OPTION_LIST_CHANGED`가 발생하지 않아 새 `sony_c710n_option_list` 로그는 출력되지 않았다. 11-17 실패가 옵션 수·라벨·중복 중 어느 원인이었는지는 이번 결과로도 소급해 확정할 수 없다. 로그가 실제 응답에서 출력되는지도 아직 확인되지 않았다.
- **Marshall MOTIF II A.N.C.(SKU 1006450)**: `marshall_visible_price_check stage=PURCHASE_AREA regularMatches=1 purchaseAreas=2`가 출력됐다. 구조화 가격과 일치하는 정상 가격 영역은 1개였으나 장바구니 버튼 하나를 가진 구매 영역 후보가 2개여서 첫 불일치 단계에서 거절됐다. 두 영역이 같은 상품의 중복 표시인지 다른 상품 영역인지, 각 금액이 무엇인지는 로그에 없어 판단하지 않는다. 11-17 실패도 같은 단계였는지는 당시 로그가 없어 확인할 수 없다.
- **Marshall MINOR IV**: 다시 `UNAVAILABLE`이었다. 구매 영역 대조 전에 거절되는 경로라 `marshall_visible_price_check` 로그가 없었다. 로그 부재로 품절·판매 종료를 추정하지 않는다.
- **QCY HT10 Hi-Res**: 다시 `PRODUCT_MISSING`이었다. 아래 출처 점검에서 판매 목록 부재를 확인해 비활성화했다.

새 실패 7건(앤커 5, 젠하이저, 삼성)은 기존 판매처별 검증기에서 단계 진단 로그가 없는 경로다. 앤커 5개가 같은 회차에 모두 같은 코드로 실패해 판매처 공통 변경 가능성이 있지만 근거가 없어 원인을 단정하지 않는다. 검증을 통과시키기 위한 파서 변경은 하지 않았다.

## 사양 결과

DB 예약이 도래한 상태에서 일회성 실행기로 Java 사양 검증기 24개를 한 번씩 실행했다. Sony는 기존 Node helper(`node scripts/catalog/sony-facts.mjs --once`)로 처리했다. 예약은 25개 제품 모두 외부 요청 전에 7일 뒤로 기록됐다.

- VERIFIED: 24개 제품의 37개 항목(`fact_reviews`가 11-29 09:41 UTC로 갱신됨, Sony는 09:41:29.430Z). 항목 수는 [요약](summary.json), 항목 목록은 [실행 후](after.json)를 따른다.
- 실패: QCY HT10 Hi-Res `SOURCE_UNAVAILABLE`(출처 404). 확인 시각을 연장하지 않았고 이전 `fact_reviews` 값을 그대로 유지했다.
- 연속 두 번째 실행에서 추가 요청은 없었다.
- 변경된 37개 확인 시각은 모두 사양 실행기 시작(09:40:57 UTC) 이후 값이다. 가격 worker는 사양 시각을 바꾸지 않았다.

이와 별도로 manifest 점검을 위해 직접 HTTP로 qcy.com T13 Pro 페이지(curl 429 2회, Node 200 1회)와 qcystore 페이지·검색·카테고리 목록을 수동 조회했다. Firecrawl과 OpenAI는 사용하지 않았다.

## 데이터 보존과 API 검증

[실행 전](before.json)·[후](after.json)는 공개 카탈로그 metadata의 PostgreSQL JSON이다. 25개 제품의 revision과 `facts::text` 원문은 실행 전후 동일했다. `fact_reviews`는 JSON 숫자 원문을 보존해 BigInt 나노초로 비교했다. 37개 항목만 실행 구간 안의 더 나중 시각으로 바뀌었고, HT10 항목은 그대로였으며 역행·이상값은 없었다. 신규 관측은 25건, 원본 Flyway version은 24로 유지됐다. 원본 결정 행 digest는 실행 전, 가격·사양 실행 후, API 검증 후 모두 일치했다. digest는 저장하지 않았다.

API 검증에서는 일회성 PostgreSQL에 최신 backend를 한 번 기동해 V30까지 migration했다. 이어서 원본 `catalog_products` 27행만 복사하고 backend를 다시 기동했다. 이 과정에서 변경된 manifest가 적용돼 T13 Pro revision 3(`fact_reviews` 초기화, 가격 유지)과 HT10 revision 2 비활성이 반영됐다. 원본 사용자·결정 데이터는 복사하지 않았고 외부 수집·검색·AI는 꺼 두었다.

60만원·추가 필수 조건 없음·외부 동의 false로 결정을 만들고 추가 탐색을 5회 수행했다(마지막 회차는 `NO_NEW_PRODUCTS`). 후보 24개 중 **RECOMMENDED 15개, UNKNOWN 9개**였다. RECOMMENDED 15개의 가격과 확인 시각은 원본 DB offer와 나노초 단위로 일치했다. UNKNOWN 9개는 이번 가격 실패 제품이며 offer가 없었다. 임시 결정은 DELETE 204로 휴지통 처리했고 backend 종료 후 일회성 컨테이너를 제거했다. 원본 PostgreSQL은 다른 연결 0개를 확인한 뒤 처음 상태인 정지로 복원했다. [API 결과](api-result.json)를 따른다.

## 출처 점검과 manifest 변경

[11월 23일 예약 실행](https://github.com/lawliet62/Decision-Assistant/actions/runs/45180050771)은 `schedule`, 생성 13:02:56 UTC, `failure`였다. 38개 항목 중 35개 QUOTE_PRESENT, 제목 MISMATCH 0건이었다. 실패·기한 경고는 다음 네 항목이다. 예상 제목 수정은 필요하지 않았다.

- `qcy-t13-pro / 호환성`: QUOTE_PRESENT, 제목 MATCH, 점검 기한 2026-11-27T16:45:45.617Z(7일 이내 점검 필요)
- `qcy-ht10-hires / ANC 지원`: UNAVAILABLE (HTTP_404), 제목 UNAVAILABLE
- `sony-wf-c710n-glass-blue / ANC 지원`: UNAVAILABLE (HTTP_403), 제목 UNAVAILABLE
- `sony-wf-c710n-glass-blue / 호환성`: UNAVAILABLE (HTTP_403), 제목 UNAVAILABLE, 점검 기한 2026-12-13T11:13:37.475Z

Sony 403은 GitHub runner의 요청 결과이며, 같은 날 개발 PC의 Node helper는 두 출처를 200으로 읽어 검증했다.

### manifest 기한 점검

`CatalogProduct.Fact.reviewDueAt()` 기준(HARDWARE 90일, SOFTWARE 30일)으로 활성 25개 제품의 38개 항목을 점검했다. 2026-11-29 기준 manifest 시각으로 만료된 항목은 T13 Pro 호환성 하나였다. 12월 중순(12-16 이전)까지 만료되는 항목은 아래 SOFTWARE 6개다. 모두 자동 확인 범위 안이며 이번 실행에서 DB `fact_reviews`가 11-29로 갱신됐다. 자동 확인 범위 밖 항목은 없었다.

| 제품 / 항목 | manifest 기한 | DB 확인(11-29 UTC) |
|---|---|---|
| anker-liberty5-a3957 / 호환성 | 2026-12-04T22:51:00Z | 09:41:07 |
| sony-wf-c710n-glass-blue / 호환성 | 2026-12-13T11:13:37.475Z | 09:41:29.430 |
| jbl-tune-beam2-black / 호환성 | 2026-12-13T12:25:02.769Z | 09:41:15 |
| samsung-galaxy-buds4-white / 호환성 | 2026-12-13T13:05:28.887Z | 09:41:17 |
| apple-airpods-pro-3 / 호환성 | 2026-12-13T16:27:36.731Z | 09:41:09 |
| apple-airpods-5-wireless / 호환성 | 2026-12-13T16:27:37.299Z | 09:41:08 |

DB 확인 시각은 개발 DB에만 있다. 사양 자동 갱신을 켜지 않은 환경과 GitHub 점검은 manifest 시각을 사용하므로 위 6개 항목은 그 기한에 만료 또는 경고 대상이 된다. 이번 PR에서는 연장하지 않았다.

### 변경 내용

1. **qcy-t13-pro revision 2→3**: 호환성 `fetchedAt`을 2026-10-28T16:45:45.617Z에서 2026-11-29T09:45:04Z로 바꿨다. 같은 시각 `https://www.qcy.com/products/qcy-t13-pro`를 직접 조회해 HTTP 200을 받았다. 제목은 `QCY T13 Pro – QCY Official`, canonical은 같은 URL이었다. Spec Basic 영역에서 `Product Name: QCY T13 Pro`, `Type: In-Ear`, `Compatible Systems: iOS / Android`, `Water Resistance Range: IPX4`를 한 영역에서 확인했다. 구성품(`QCY T13 Pro`, `User Manual`, `Type-C Charging Cable`, `Ear Tips*2 pairs`)도 같은 페이지에 있었다. 국내 판매 상품(1033)은 같은 날 같은 identity로 가격 VERIFIED였다. 다른 두 항목의 시각은 바꾸지 않았다. 처음 curl 요청 두 번은 HTTP 429였고 Node fetch로 다시 조회했다.
2. **qcy-ht10-hires revision 1→2, `active:false`**: [출처 변화 절차](../../troubleshooting/catalog-source-drift.md)대로 상품 이동 여부를 확인했다. 2026-11-29 09:43-09:44 UTC에 직접 HTTP로 조회한 결과는 다음과 같다.
   - 고정 주소 `product_no=924`는 HTTP 404였다.
   - 공식몰 검색 `HT10`, `에일리버즈`, `에일리버즈 프로 플러스`, `HT10 Hi`, `Hi-Res`, `AilyBuds Pro+`에서는 HT10 AilyBuds Pro(952 블랙, 926 화이트)와 `HT10 / HT10 Hires 실리콘케이스`(923)만 나왔다.
   - HT10 AilyBuds Pro가 진열된 `블루투스 이어폰/헤드셋` 카테고리(`cate_no=24`, 3쪽 46개 상품)에도 HT10 Hi-Res는 없었다. 다른 카테고리 전체를 확인한 것은 아니다.
   - 952의 제목은 `QCY HT10 AilyBuds Pro 노이즈캔슬링 블루투스 이어폰 에일리버즈 프로 블랙`이었다. LDAC 문구는 없었고 Hi-Res 문구는 추가 구성 케이스 이름에만 있었다. 따라서 952는 다른 모델로 보고 같은 모델의 번호 이동으로 판단하지 않았다.
   - 11-09·11-16·11-23 주간 점검 404, 11-17·11-29 Firecrawl `PRODUCT_MISSING`과 함께, T13 ANC 전례대로 비활성화했다.
   - 국내 공식몰 판매 목록에서 빠진 것만 확인했다. 제조사 단종이나 ANC 사양 변경은 확인하지 않았다. 등록 이력과 `check-sources.mjs`의 고정 주소는 유지한다(비활성 제품은 점검하지 않는다).

manifest 변경은 개발 DB에 반영하지 않았다. 원본 DB에서는 importer를 실행하지 않았으므로 DB는 T13 Pro revision 2, HT10 revision 1 활성 상태다. 다음 기동 때 importer가 적용한다. 활성 수 변경에 맞춰 `CatalogPolicyTest`(활성 24), `CatalogRequirementCoverageTest`(활성 24, ANC 17), `CatalogSchedulingIntegrationTest`(Java 사양 예약 21→20, HT10 worker가 비활성 제품을 예약하지 않음)의 기대값을 갱신했다.

## 검증

- `npm run check:quick` 통과(backend unit 267개, frontend lint·typecheck 포함).
- `npm run check` 통과(backend unit 267개·PostgreSQL integration 137개, OpenAPI 계약 검사, frontend production build 포함). 첫 실행에서는 위 scheduling 기대값 21 때문에 실패했고, 기대값을 manifest 변경에 맞춘 뒤 다시 실행해 통과했다.

## 다음 예약 시각(KST)

| 예약 | 최초 | 마지막 |
|---|---|---|
| 가격(48시간) | 2026-12-01 18:37:18 | 2026-12-01 18:40:26 |
| 사양(7일) | 2026-12-06 18:41:03 | 2026-12-06 18:41:26 |

이번 회차에서 추가 가격·사양 조회는 실행하지 않는다.

## 미완료 범위

- 새 실패 7건(앤커 5, 젠하이저, 삼성)과 Marshall 2건의 원인은 확인되지 않았다. MOTIF II의 구매 영역 2개를 허용할지는 수용 조건 변경이므로 별도 결정이 필요하다. 앤커·젠하이저·삼성 검증기에는 거절 단계 로그가 없다.
- Sony `sony_c710n_option_list` 로그의 실제 응답 출력은 아직 확인되지 않았다.
- 12월 중순까지 만료되는 SOFTWARE 6개 항목의 manifest 시각은 연장하지 않았다.
- 이번 결과는 개발 DB의 단일 실행이다. 운영 환경의 상시 갱신을 활성화하거나 입증한 것이 아니다. 운영 Cloud Run·Neon에는 접근하지 않았다.

원문 HTML·비밀·원본 사용자 데이터는 보존하지 않았다. 재사용할 진단은 [운영 검증 troubleshooting](../../troubleshooting/catalog-refresh-invariants.md)에 반영했다.

## 후속 결정: Marshall MINOR IV 비활성화

2026-11-29 repository owner가 `marshall-minor-iv-black`의 비활성화를 결정했다. 11-17·11-29 개발 DB 가격 조회가 연속 `UNAVAILABLE`이었고, 같은 날 공식몰 직접 확인에서 구조화 데이터 Offer가 `OutOfStock`이며 화면에는 `품절`과 `알림받기`만 있고 장바구니가 없었다. 일시 품절인지 판매 종료인지는 확인하지 않았다. 판매처 측 상태라 parser 수정 대상이 아니므로 ADR 0026 결정 3에 따라 재조회하지 않고, 후속 비활성화 PR(#130)에서 revision 1→2, `active:false`로 바꿨다. 활성 제품은 23개(Marshall 1개)이며, 테스트 기대값은 `CatalogPolicyTest`·`CatalogRequirementCoverageTest` 활성 24→23, `CatalogSchedulingIntegrationTest` 사양 예약 20→19만 바뀌었다. 등록 이력과 `check-sources.mjs`의 고정 주소는 유지한다(비활성 제품은 점검하지 않는다). 개발 DB에는 다음 기동 때 importer가 반영한다.
