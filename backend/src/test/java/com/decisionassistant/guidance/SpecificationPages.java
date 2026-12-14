package com.decisionassistant.guidance;

/** 제품별 사양 verifier를 통과하는 최소 공식 페이지 조각. 실제 원문이 아니라 각 verifier가 대조하는 요소만 남긴다. */
final class SpecificationPages {
    private SpecificationPages() {}

    static String qcyStore(String productNo, String name) {
        return "<title>" + name + " - QCY스토어</title><h1>" + name + "</h1>"
                + "<link rel='canonical' href='https://qcystore.co.kr/product/model/" + productNo + "/'>"
                + "<script type='application/ld+json'>{\"@type\":\"ProductGroup\",\"name\":\"" + name
                + "\",\"productGroupID\":\"cafe24_ylintlshop_1_" + productNo + "\"}</script>";
    }

    static final String HT16_NAME = "QCY HT16 멜로버즈 무선 블루투스 이어폰 ANC 노이즈캔슬링 블랙";
    static final String HT10_NAME = "QCY HT10 Hi-Res ANC APP 노이즈캔슬링 블루투스 이어폰 LDAC / 블랙";
    static final String T17_NAME = "QCY T17APP 블루투스이어폰 커널형 무선이어폰 저지연 큐씨와이 초경량 블루투스5.3버전 블랙";
    static final String T29_NAME = "QCY T29 APP 블루투스이어폰 오픈형 13mm 드라이버";
    static final String HT20_NAME = "QCY HT20 멜로버즈 블루투스 무선 이어폰 노이즈캔슬링 AI마이크 C타입 커널형 게이밍";
    static final String CT06_NAME = "QCY CT06 오픈형 귀찌 무선 블루투스 이어폰 러닝 자전거 운동용 이어커프";

    static String qcySpecs(String model, String rows) {
        return "<div class='specification-content'><div class='spec-details'><p>Product Name: " + model + "</p><p>" + rows + "</p></div></div>";
    }

    static final String T13_PRO = "<title>QCY T13 Pro – QCY Official</title>"
            + "<meta name='description' content='50dB Adaptive ANC Up to 47H Playtime'>"
            + qcySpecs("QCY T13 Pro", "Type: In-Ear<br>Compatible Systems: iOS / Android<br>Water Resistance Range: IPX4");

    static final String HT19 = "<title>QCY MeloBuds N60: Affordable Wireless Earbuds with Rich Sound – QCY Official</title>"
            + "<p class='product__text subtitle'>Bluetooth 6.0, 56dB ANC, Hi-Res, 45-Hour Playtime, HT19</p>"
            + qcySpecs("QCY MeloBuds N60", "Type: In-Ear<br>Water Resistance Range: IPX5");

    static final String HT08_TITLE = "QCY, 적응형 노이즈 캔슬링 블루투스 이어폰 ‘HT08 멜로버즈 프로 플러스’ 출시";
    static final String HT08 = "<title>" + HT08_TITLE + " 도매특판 - QCY스토어</title><form id='BoardDelForm'><input id='no' name='no' value='16170'>"
            + "<div id='gd' class='xans-board-read'><div class='titleArea'><h2>" + HT08_TITLE + "</h2></div>"
            + "<div class='detail'><div class='fr-view-article'><p>QCY HT08 멜로버즈 프로 플러스는 적응형 액티브 노이즈 캔슬링 기능으로 편안한 청취를 제공한다.</p>"
            + "</div></div></div></form>";

    private static String appleSection(String section, String... items) {
        var list = new StringBuilder();
        for (var item : items) list.append("<li>").append(item).append("</li>");
        return "<div class='techspecs-section " + section + "'><ul class='techspecs-list'>" + list + "</ul></div>";
    }

    private static String apple(String model, String path, String water) {
        return "<title>" + model + " - 제품 사양 - Apple (KR)</title><link rel='canonical' href='https://www.apple.com/kr/" + path + "/specs/'>"
                + appleSection("section-audio", "액티브 노이즈 캔슬링", "적응형 오디오")
                + appleSection("section-water", water)
                + appleSection("section-requirements", AppleSpecificationVerifier.IOS_QUOTE, "iPad 모델", "Mac 모델",
                        AppleSpecificationVerifier.BASIC_AUDIO);
    }

    static final String APPLE_PRO3 = apple("AirPods Pro 3", "airpods-pro",
            "먼지, 땀, 습기에 강한 방진 및 생활 방수 디자인(IP57): AirPods&nbsp;Pro&nbsp;및 충전 케이스");
    static final String APPLE_5 = apple("AirPods 5", "airpods-5", "먼지, 땀, 습기에 강한 방진 및 생활 방수 디자인(IP57)");

    static final String MOTIF_URL = "https://www.marshall.com/kr/ko/product/motif-ii-anc?pid=1006450";
    static final String MOTIF = "<link rel='canonical' href='" + MOTIF_URL + "'><h1>MOTIF II A.N.C.</h1>"
            + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"MOTIF II A.N.C.\",\"sku\":\"1006450\",\"url\":\"" + MOTIF_URL + "\"}</script>"
            + "<div><p>액티브 노이즈 캔슬링</p><div><p>예</p></div></div>";

    static final String MINOR_IV_URL = "https://www.marshall.com/kr/ko/product/minor-iv?pid=1006653";
    static final String MINOR_IV = "<link rel='canonical' href='" + MINOR_IV_URL + "'><h1>MINOR IV</h1>"
            + "<script type='application/ld+json'>{\"@type\":\"Product\",\"name\":\"MINOR IV\",\"sku\":\"1006653\",\"url\":\"" + MINOR_IV_URL + "\"}</script>"
            + "<div><div>방수</div><div>이어버드 IPX4</div></div>";

    static final String SENNHEISER = """
            <link rel='canonical' href='https://kr.sennheiser-hearing.com/product/모멘텀-트루-와이어리스-5/731/'>
            <h1>모멘텀 트루 와이어리스 5</h1>
            <script type='application/ld+json'>{"@type":"ProductGroup","name":"모멘텀 트루 와이어리스 5","productGroupID":"cafe24_bnispace_1_731"}</script>
            <div class='table-wrapper'>
              <div class='table-row'><div class='label'>액티브 노이즈 캔슬링</div><div class='description'>하이브리드 적응형 ANC</div></div>
              <div class='table-row'><div class='label'>방진·방수 등급</div><div class='description'>IP54 방진 및 생활 방수 (이어버드만 해당)</div></div>
            </div>
            """;

    static final String P31I = "<title>Soundcore P31i | 完全ワイヤレスイヤホンの製品情報 | Anker Japan 公式オンラインストア</title>"
            + "<link rel='canonical' href='" + AnkerP31iSpecificationVerifier.URL + "'><h1>Soundcore P31i</h1>"
            + "<meta name='description' content='Soundcore P31iならAnker (アンカー) Japan 公式オンラインストア。アクティブノイズキャンセリング搭載。最大10時間再生。'>";

    static final String AEROCLIP = "<title>에어로클립 오픈형 러닝 블루투스이어폰 A3388</title><h1>" + AnkerProductVerifier.AERO_NAME + "</h1>"
            + "<link rel='canonical' href='https://ankerkorea.co.kr/product/anker/45/'>"
            + "<script type='application/ld+json'>{\"@type\":\"ProductGroup\",\"name\":\"" + AnkerProductVerifier.AERO_NAME
            + "\",\"productGroupID\":\"cafe24_ankerkr_1_45\"}</script>";

    static final String LIBERTY = """
            <title>soundcore Liberty 5 | Noise-Cancelling Earbuds with Dolby 3D Audio</title>
            <link rel="canonical" href="https://www.soundcore.com/products/a3957-liberty-5-tws-earbuds">
            <h1>soundcore Liberty 5 | Noise-Cancelling Earbuds with Dolby Audio</h1>
            <meta name="description" content="Buy soundcore Liberty 5 earbuds with Dolby 3D Audio, adaptive ANC, and premium sound.">
            <strong>Real-Time Adaptive ANC 3.0:</strong>
            <div><h2>Specs</h2><table><tbody><tr><td>Multipoint Connection</td><td>Yes</td></tr></tbody></table></div>
            """;

    static final String LIBERTY_PRO = "<title>Soundcore Liberty 5 Pro | ワイヤレスイヤホンの製品情報 | Anker Japan 公式オンラインストア</title>"
            + "<link rel='canonical' href='" + AnkerLibertyProSpecificationVerifier.URL + "'><h1>Soundcore Liberty 5 Pro</h1>"
            + "<div class='pfs-text'><h3>IP55 防塵・防水規格</h3><p>IP55の防塵・防水規格に対応しています。</p></div>"
            + "<div class='pfs-text'><h3>Anker史上最高(※1)のノイズキャンセリング</h3>"
            + "<p>究極の静けさを実現する、ウルトラノイズキャンセリング 4.0を搭載。</p></div>";

    static final String AUDIO_TECHNICA_SQ1 = "<title>完全ワイヤレスイヤホン『ATH-SQ1TW2NC』が登場｜オーディオテクニカ</title>"
            + "<p>新製品の特長</p><span class='style_bold'>" + AudioTechnicaSpecificationRefreshWorker.QUOTE + "</span>";

    static final String AUDIO_TECHNICA_AC5 = "<link rel='canonical' href='" + AudioTechnicaProductVerifier.AC5_URL + "'>"
            + "<script type='application/ld+json'>{\"@type\":\"ProductGroup\",\"name\":\"ATH-AC5TW\",\"productGroupID\":\"cafe24_audiotechnica_1_921\"}</script>"
            + "<div class='xans-product-detail'><div class='detail_name'><h2>ATH-AC5TW</h2><p>무선 오픈이어 이어폰</p></div></div>";
}
