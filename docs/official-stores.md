# 공식 판매처 추천의 수집 범위

`official-kr-v2`는 국내·한국어 판매 페이지를 먼저 검색한다. 공식 판매처 여부는 `OfficialStorePolicy`의 정확한 호스트·상품 경로에 한정한다. 검색 결과 제목이나 AI의 판단으로 판매자를 등록하지 않는다. 전체 브랜드·전체 시장의 카탈로그가 아니다.

| 판매처 | 허용 범위와 확인 근거 |
| --- | --- |
| 삼성닷컴 | `www.samsung.com/sec/`의 이어폰·휴대폰·태블릿·노트북·모니터 개별 상품 경로. [공식 제품 페이지](https://www.samsung.com/sec/buds/galaxy-buds-fe-r400/SM-R400NZWAKOO/) |
| Apple 한국 스토어 | `www.apple.com/kr/shop/`의 구매·상품 경로. [공식 구매 페이지](https://www.apple.com/kr/shop/buy-airpods/airpods-pro-3) |
| LG전자 | `www.lge.co.kr`의 모니터·노트북 개별 상품 경로. [공식 제품 페이지](https://www.lge.co.kr/product/monitors/27gs85q) |
| QCY 한국 공식몰 | `qcystore.co.kr/product/`의 상품 번호가 있는 경로. [QCY KOREA 공식 유통 안내](https://www.qcykorea.com/default/customer/customer17.php?com_board_basic=read_form&com_board_id=17&com_board_idx=1&com_board_page=&com_board_search_code=&com_board_search_value1=&com_board_search_value2=&sub=01)에서 연결한 판매처 |
| QCY 공식 스마트스토어 | 위 공식 유통 안내로 확인한 `smartstore.naver.com/ylintl/products/` 경로만 허용. 다른 판매자나 네이버 전체 도메인은 허용하지 않음 |
| 삼성닷컴 JBL 공식 판매 | [JBL 한국 제조사 제품 페이지](https://kr.jbl.com/TUNE-BEAM-2.html?dwvar_TUNE-BEAM-2_color=Black-APAC-Current)가 연결한 [TUNE BEAM 2 블랙](https://www.samsung.com/sec/harman-life-style-audio/jbl-earphone-tunebeam2-d2c/JBLTBEAM2BLKAS/) 단일 SKU만 허용. 다른 하만 경로·색상·query는 미지원 |
| 삼성닷컴 버즈4 화이트 | [고정 구매 페이지](https://www.samsung.com/sec/buds/galaxy-buds4/buy/?modelCode=SM-R540NZWAKOO)의 SM-R540NZWAKOO 한 SKU에 한정. 기존 개별 상품 canonical과 선택 모델·색상을 대조하며 다른 modelCode·추가 query는 미지원 |
| 소니 한국 공식 스토어 | [공식 이어폰 목록](https://store.sony.co.kr/products/audio/wireless_earphones)에서 연결한 `store.sony.co.kr/product-view/128838586`의 WF-C710N 글래스 블루는 실제 검증 후 활성 등록. `109871591`의 Float Run은 실제 구매 영역 검증 실패로 비활성 유지 |
| Marshall 한국 공식 스토어 | [공식 이어폰 목록](https://www.marshall.com/kr/ko/headphones/earbuds)에서 연결한 MOTIF II A.N.C. 블랙(`pid=1006450`)과 MINOR IV 블랙(`pid=1006653`)에 한정. MINOR IV는 2026-11-29 품절 상태 연속 확인으로 비활성. 실제 응답과 검증 범위는 [평가](evaluations/catalog-2026-10-29/README.md)에 기록 |
| BOSE 한국 공식 온라인 스토어 | [QC 이어버드(New) 아이스 블루](https://www.bose.co.kr/357/?idx=307) 한 상품에 한정. 단일 색상·상품 번호·구매 가격을 검증하며 사양은 미확인 |
| 앤커코리아 공식 스토어 | [P31i(R60i NC) D1202](https://ankerkorea.co.kr/product/detail.html?product_no=43), [P41i A3937](https://ankerkorea.co.kr/product/detail.html?product_no=91), [에어로클립 A3388](https://ankerkorea.co.kr/product/detail.html?product_no=45), [리버티 5 A3957](https://ankerkorea.co.kr/product/detail.html?product_no=40), [리버티 5 프로 D1203](https://ankerkorea.co.kr/product/detail.html?product_no=154)에 한정. 상품 구성과 할인 판매가를 대조하고 사양은 각각 동일 모델 공식 페이지에서 확인 |
| 젠하이저 한국 공식 스토어 | [공식 스토어](https://kr.sennheiser-hearing.com/)의 MOMENTUM True Wireless 5 상품 731과 해당 색상 구성에 한정. 가격 검증은 카탈로그 전용이며 해당 상품을 활성 등록 |
| 오디오테크니카 한국 공식 수입원 | [ATH-SQ1TW2NC 상품 955](https://audio-technica.co.kr/product/ath-sq1tw2nc/955/)와 [ATH-AC5TW 상품 921](https://audio-technica.co.kr/product/ath-ac5tw/921/)에 한정. 각 상품의 색상별 모델·재고·동일 판매가와 구매 영역을 검증하며 카탈로그 전용으로 사용 |

등록 근거 확인일: 2026-09-24. 판매처 추가·변경 시 공식 브랜드 페이지의 연결 근거를 이 문서에 남기고, 다른 호스트·판매자·경로·리다이렉트를 배제하는 테스트를 함께 갱신한다. 검색은 카테고리별 공식 상품 경로의 OR 질의 한 번으로 제한하며, 찾지 못한 브랜드를 임의 사이트로 대체하지 않는다.

## 가격과 이미지

동일한 Firecrawl 수집 응답의 Markdown과 raw HTML을 사용한다. 추천 상품은 `maxAge=0`, `storeInCache=false`로 요청한다. [Firecrawl의 scrape 계약](https://docs.firecrawl.dev/api-reference/endpoint/scrape)에 있는 최종 `metadata.url`을 확인하고, 수집 HTML의 JSON-LD Product/Offer를 jsoup와 Jackson으로 로컬 파싱한다. 별도 페이지·이미지 요청이나 AI 추출 호출은 추가하지 않는다. 전체 HTML은 저장하거나 AI로 보내지 않는다.

단일 제품에 연결된 양수 KRW 판매가만 사용한다. AggregateOffer, 구성별 복수 가격, 회원·조건부 가격 명시, 기간이 지난 가격, 품절·중고 등은 제외한다. ProductGroup은 색상만 다르고 모든 판매가가 같은 경우만 묶는다. 용량·구성이 다르면 묶지 않는다. 구조화 데이터가 없거나 해석할 수 없는 페이지는 가격 미확인으로 제외하므로 지원 판매처 안에서도 추천 가능한 제품이 줄어들 수 있다.

2026-10-01 실제 수집에서 확인한 다음 판매처 표현도 같은 기준으로 처리한다. 검색·수집·AI 호출 상한과 `official-kr-v2`의 가격·필수 조건 정책은 유지한다.

- LG의 `/notebook/모델`과 `/product/notebook/모델`(모니터도 동일)은 같은 호스트·제품군·모델일 때만 같은 상품 주소로 본다. 다른 모델을 가리키는 canonical은 제외한다. 최종 URL 누락·다른 최종 상품·다른 canonical은 계측 사유를 구분한다. 실제 구형 노트북 페이지에는 최종 URL의 모델과 canonical의 모델이 다른 사례도 있어 경로 별칭만으로 판매 가능한 후보가 되지는 않는다.
- [QCY HT16](https://qcystore.co.kr/product/detail.html?product_no=990)·[HT19](https://qcystore.co.kr/product/detail.html?product_no=1012)의 `variesBy: ["선택"]`은 모든 variant의 유일한 추가 속성이 `선택=블랙/화이트`이고 이름이 그룹명+해당 색상일 때만 색상으로 해석한다. 모르는 값·추가 구성·다른 모델·다른 가격은 허용하지 않는다. 이는 일반적인 `선택` 옵션을 색상으로 간주하는 규칙이 아니다.
- 검증된 QCY 색상 그룹은 말미 블랙·화이트를 제외한 공개 제품명으로 중복을 제거한다. 색상별 별도 상품 번호를 두 개의 비교 모델로 세지 않는다. 일반 상품·다른 판매처의 SKU 식별은 유지한다. 추가 탐색에서는 과거 공식 QCY 후보의 이름도 새 색상 그룹 식별자에 연결하여 제외하되, 저장된 SKU·사양·판정을 재작성하지 않는다.

v2는 JSON-LD 금액을 같은 상품 구매 영역의 라벨·금액과 대조한다. 상품 microdata 내부의 구매 행, QCY의 상품 판매가 표, LG의 구매 가격 행을 지원한다. 회원·쿠폰·카드 가격 또는 구매 영역 연결 불명확은 제외하며 할인 전 가격으로 대체하지 않는다. 사이트 전체의 회원 안내를 해당 판매가의 조건으로 오인하지 않는다. LG `pricing_info_box`와 사양 `pdp-pc-specs-more`, QCY `xans-product-detail` 가격 표의 구조는 2026-09-30 공개 상품 페이지에서 확인했다. selector 변경은 회귀 fixture와 함께 검토한다.

구조화 상품 속성·사양 표의 항목/값을 제품 식별자에 연결해 AI와 서버가 같은 근거를 사용한다. 선택한 필수 사양·호환성부터 6,000자 근거 예산에 배치한다. 단위 분리와 기본 용량 뒤의 확장 슬롯은 한정한 서버 규칙으로 정규화하고 원문을 보존한다. 이미지의 OCR이나 추가 fetch는 하지 않는다.

소니 Float Run은 JSON-LD가 없는 예외로, 단일 구매 영역과 고정된 상품명·구매 버튼·단일 판매가를 확인하고 색상이나 추가 선택 항목이 나타나면 거절한다. 조건부 가격·불명확한 모델도 제외한다. 검증되지 않은 파서는 카탈로그 갱신에서만 실행하며 기존 실시간 탐색에서는 공식 가격으로 승격하지 않는다. 단위 fixture만 통과했으며 실제 Firecrawl 응답에서 구매 영역을 단일하게 식별하지 못해 판매가 검증은 아직 성공하지 않았다.

Marshall MOTIF II A.N.C.와 MINOR IV 블랙의 검증기는 고정된 SKU·상품명·재고와 구조화 가격을 확인하고 같은 금액의 정상 가격 및 장바구니 영역 표시를 대조한다. 다른 SKU·가격·비활성 버튼은 거절한다. MINOR IV는 2026-11-29 비활성화 이후 가격을 조회하지 않는다. 이미지는 별도 CDN 권한 검토 전까지 사용하지 않는다.

BOSE 상품 307은 단일 아이스 블루 옵션의 코드와 표시가, 상품 구조화 가격·재고, 구매 영역의 상품 코드를 대조한다. 옵션이나 판매 화면이 달라지면 가격을 보류하며, 이미지와 미확인 사양은 제공하지 않는다.

QCY CT06 상품 994는 세 색상의 상품 코드·재고와 동일 판매가를 구매 선택지와 대조한다. 다른 색상이나 구성이 추가되거나 한 색상이라도 품절이면 가격을 보류한다.

앤커 상품 43·45·40·154는 각각 구조화 가격·등록된 색상·재고와 선택지 및 추가금, 화면 정상가·일반 할인 판매가와 페이지의 가격 변수를 대조한다. 모든 색상의 구조화 가격은 하나여야 하고, 색상별 선택지 가격(`option_price`)은 모두 화면 정상가와 같아야 한다. 구조화 가격의 만료 시각까지 72시간보다 적게 남았다면 가격을 보류한다. 회원·쿠폰 등 조건부 금액은 사용하지 않으며 구조가 바뀌거나 색상 중 하나라도 확인이 안 되면 가격을 보류한다.

앤커 상품 91은 단일 상품의 모델·상품 코드·재고, 구조화 가격과 화면 정상가·일반 할인 판매가를 대조한다. 옵션이 새로 생기거나 재고·구매 가능 여부가 불명확하면 가격을 보류한다.

앤커 5개 상품은 구조화 가격(JSON-LD Offer `price`)의 두 구조를 모두 수용한다(2026-12-04 owner 결정, #151). 구조화 가격이 화면 정상가와 같으면 기존 구조, 화면 할인가와 같으면 새 구조(운영 거절은 2026-12-02부터, 직접 관측은 2026-12-03·12-05)로 보고, 둘 다 아니면 가격을 보류한다. 두 구조 모두 화면 할인가는 0보다 크고 화면 정상가 이하여야 하며, 페이지의 할인가 변수와 같아야 한다. 저장하는 가격은 두 구조 모두 화면 할인가다. 판정 근거와 잔여 위험은 [거절 단계 진단](troubleshooting/catalog-price-rejection-stages.md#앤커-json-ld-가격이-할인가로-바뀜)에 있다.

젠하이저 상품 731은 다섯 색상의 SKU·공식 상품 URL·InStock·동일 가격과 구매 영역의 선택 항목·표시 가격·구매 버튼을 대조한다. 조건부 가격과 불일치, 숨겨진 버튼은 거절한다. Firecrawl이 구매 링크의 JavaScript 동작을 제거하므로 링크의 동작 자체를 검증했다는 뜻은 아니다. 이 예외는 카탈로그 가격 경로에서만 사용하며 실제 Firecrawl 파서 검증은 단일 시점이다. ANC·이어버드 IP54의 주간 사양 자동 확인을 지원한다.

이미지는 해당 Product의 이미지 필드만 사용하며 판매처별 확인한 이미지 호스트로 제한한다. 공식 이미지 CDN 호스트가 새로 필요하면 해당 상품 페이지의 근거와 테스트를 추가한다. 누락·차단·로딩 실패 시 대체 영역을 표시한다. 브라우저가 직접 요청하고 `referrerPolicy="no-referrer"`를 사용한다. IP 전송은 입력 화면에 안내한다. 이미지의 안전성·저작권이나 제품의 품질·정품·재고를 인증한다는 의미가 아니다.

확인한 이미지 호스트는 삼성 상품 페이지의 `images.samsung.com`, Apple 구매 페이지의 `store.storeimages.cdn-apple.com`, QCY 상품 페이지의 `qcystore.co.kr`, [LG 상품 페이지](https://www.lge.co.kr/product/monitors/27gs50f)의 `www.lge.co.kr`이다. 같은 제품군 이름이라도 사양 인용은 판매가를 확인한 그 상품 페이지에 한정하여 다른 구성의 사양과 결합하지 않는다.

## 사용자 안내와 기존 데이터

홈과 조건 입력은 capabilities의 현재 정책 버전을 사용한다. 결과는 저장된 실행의 정책 버전을 사용하고, 카드·비교 표는 저장된 공식 offer가 있는 항목에만 판매처 정보를 표시한다. 과거 추천과 직접 입력에는 공식 여부를 소급하지 않는다. 홈·입력·결과 모두 다른 판매처·할인 경로가 더 저렴할 수 있음을 눈에 보이는 본문으로 안내한다.

기본 추천은 최소 사양을 모두 확인했고 예산 안에 있는 제품을 가격·이름 순으로 표시한다. 미확인·미달은 접힌 별도 목록에 둔다. 후보를 비교에 넣는 것은 여전히 사용자의 선택이며 수집 사양은 UNREVIEWED로 남는다. 제공되는 가격은 조회 시점의 상품 판매가이며 배송비·추가 할인은 판매처에서 확인한다.

v2의 기본 추천에는 선택한 호환성도 충족해야 한다. 이어폰의 기본 플랫폼 연결·사용과 앱·기기별 추가 기능을 구분하며 후자는 사양과 제약으로 별도 표시한다. 설명은 검증 결과에서 서버가 구성한다. v1 후보·설명은 새 기준으로 재작성하지 않고 과거 기준임을 표시한다. [ADR 0014](decisions/0014-evidence-based-discovery-validation.md)에 변경 이유와 한계를 기록한다.

2026-10-29 카탈로그 확장에서는 [AirPods Pro 3 구매 페이지](https://www.apple.com/kr/shop/buy-airpods/airpods-pro-3)의 Offer SKU `MFHP4KH/A`, 단일 구매 선택 링크와 표시 금액을 확인했다. AirPods 5 무선 충전 케이스 모델은 두 구매 선택지 중 유일하게 선택된 항목의 URL·SKU·가격을 단일 Offer와 대조한다. Apple의 금액은 `₩`가 숫자 앞에 오므로 전용 구매 영역에서만 처리한다. 기존 AirPods 4 구매 주소가 AirPods 5로 이동하는 사례를 확인했으며 다른 세대로의 이동은 계속 거절한다. 삼성 버즈3 FE의 확인한 직접 응답은 제품 JSON-LD가 없는 공통 페이지여서 신규 카탈로그로 등록하지 않았다. 이는 모든 삼성 제품이나 Firecrawl 응답이 수집 불가능하다는 결론은 아니다.

Sony WF-C710N 글래스 블루는 카탈로그 전용이다. 공식 목록에서 연결한 고정 상품 번호 128838586에만 색상 선택 actions를 적용하고 같은 모델·색상·수량 1·판매가·동일 소계·활성 구매 링크를 대조한다. 상대 URL과 같은 공식 HTTPS 절대 주문 URL만 허용한다. 옵션·canonical·조건이 바뀌면 거절한다. [실제 검증](evaluations/sony-c710n-2026-11-13/README.md)을 통과했으며 Float Run은 비활성으로 유지한다. 이 페이지에는 구조화 재고·재고 상한이 없어 구매 링크와 옵션 표기가 유일한 구매 가능 근거다. 구매 링크(`a.direct`) 자신이나 상위 요소에 `hidden`·`disabled`·`aria-disabled="true"` 속성 또는 inline style `display: none`·`visibility: hidden`(`collapse`)이 있으면 `PURCHASE_LINK_HIDDEN`으로 거절한다. 선택 옵션(`a.opt_list`)에는 적용하지 않는다. 닫힌 옵션 목록 안의 옵션은 정상 상태에서도 숨겨져 있을 수 있다. class 이름·`aria-hidden`·외부 CSS에 의한 숨김과, 링크는 보이지만 실제로는 품절인 상태는 HTML만으로 판정할 수 없어 이 검사 뒤에도 통과한다.

JBL TUNE BEAM 2 블랙은 카탈로그 전용이다. 렌더링된 구매 영역에서 단일 Product/Offer·SKU·수량 1·재고 상한·활성 버튼을 대조한다. JSON 가격, 명시된 기준가, 선택 총액, 최대 혜택가의 숫자가 모두 같을 때만 기준가를 확인 가격으로 사용한다. 조건별 금액이 다르거나 초기 HTML의 빈 필드만 있으면 보류한다. 구매 버튼 자신의 조건을 통과해도 버튼이나 상위 요소에 `hidden`·`disabled`·`aria-disabled="true"` 속성 또는 inline style `display: none`·`visibility: hidden`(`collapse`)이 있으면 활성 버튼으로 보지 않고 `PURCHASE_BUTTON_HIDDEN`으로 거절한다. class 이름·`aria-hidden`·외부 CSS에 의한 숨김은 HTML만으로 판정할 수 없어 보지 않는다. 최대 혜택가 단독 숫자와 제조사 안내 사이트의 판매 가능 플래그는 국내 구매 증거로 사용하지 않는다. [실측](evaluations/jbl-tune-beam2-2026-11-13/README.md)을 참고한다. 이미지는 새 외부 전송 범위를 추가하지 않도록 사용하지 않는다.

Samsung 버즈4 화이트는 카탈로그 전용이다. ProductGroup 전체 가격을 합치지 않고 선택 화이트 SKU의 Offer와 렌더링된 모델·색상·수량·구매 상태를 연결한다. 기준가에서 공개 즉시 할인만 뺀 금액이 혜택가·총액과 같고 카드가 금액대 미달성·미선택인 경우만 수용한다. 즉시 할인이 있으면 공개 행사 기간이 관측 후 72시간 전체를 포함해야 한다. [실측](evaluations/samsung-buds4-2026-11-13/README.md)을 따른다.
