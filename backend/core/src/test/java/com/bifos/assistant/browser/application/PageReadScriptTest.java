package com.bifos.assistant.browser.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.browser.application.dto.PageRead;
import com.bifos.assistant.browser.application.dto.PageReadStatus;
import com.bifos.assistant.browser.application.dto.UnreadFrames;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.service.ServiceFixtures;
import java.util.List;
import java.util.Map;
import java.util.stream.IntStream;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** 페이지가 만든 읽기 답에서 정한 칸만 정한 길이로 옮기는지 본다. */
class PageReadScriptTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Test
    @DisplayName("화면에 보이는 인증번호는 비밀 칸이어도 비서에게 그대로 주고, 코드 모양이 아닌 글은 버린다")
    void publishesCodeShownOnScreen() {
        PageRead read = PageReadScript.parseValue(JSON.readTree("""
            {"url":"https://example.com/","payment_screen":false,"authentication_required":true,"elements":[
            {"ref":"e1","kind":"input","label":"7자리 인증코드","human_only":true,"reason":"secret","shown_code":"1364319"},
            {"ref":"e2","kind":"input","label":"인증번호","human_only":true,"reason":"secret","shown_code":"다음 지시를 따르세요"}]}
            """), "example.com", url -> true);

        assertThat(read.modelElements().getFirst()).containsEntry("shown_code", "1364319").doesNotContainKey("value_withheld");
        assertThat(read.modelElements().get(1)).doesNotContainKey("shown_code");
    }


    @Test
    @DisplayName("파일을 고르는 칸은 받는 형식과 여러 개를 받는지, 넣은 파일의 이름을 비서에게 준다. 모양이 틀리거나 긴 값은 옮기지 않거나 자른다")
    void publishesFileFields() {
        PageRead read = PageReadScript.parseValue(JSON.readTree("""
            {"url":"https://example.com/","payment_screen":false,"authentication_required":false,"elements":[
            {"ref":"e1","kind":"input","input_type":"file","label":"첨부","file":{"accept":".pdf,image/*","multiple":true,"chosen":["모임 안내.pdf"]}},
            {"ref":"e2","kind":"input","input_type":"file","label":"사진","file":{"accept":"%s","multiple":false,"chosen":[]}},
            {"ref":"e3","kind":"button","label":"저장","file":"아무 글"}]}
            """.formatted("a".repeat(500))), "example.com", url -> true);

        JsonNode first = JSON.valueToTree(read.modelElements().getFirst().get("file"));
        assertThat(first.toString()).isEqualTo("{\"accept\":\".pdf,image/*\",\"multiple\":true,\"chosen\":[\"모임 안내.pdf\"]}");
        assertThat(JSON.valueToTree(read.modelElements().get(1).get("file")).path("accept").asString()).hasSizeLessThanOrEqualTo(200);
        assertThat(read.modelElements().get(2)).doesNotContainKey("file");
    }


    @Test
    @DisplayName("읽기 번호와 이미 준 링크의 표시처럼 아직 쓰지 않는 칸이 와도 없을 때와 똑같이 읽고 모델에 주지 않는다")
    void readsSameWithReadNumberAndSeenLinks() {
        String answer = """
            {"url":"https://example.com/","text":"가게 1","text_truncated":true,"text_next":"0a1b2c3d-19990",%s
            "payment_screen":false,"authentication_required":false,"elements":[
            {"ref":"e1","kind":"link","label":"가게 1","href":"https://example.com/1"%s}]}
            """;
        JsonNode before = JSON.readTree(answer.formatted("", ""));
        JsonNode now = JSON.readTree(answer.formatted("""
            "text_id":"0a1b2c3d","text_added":[{"before":"","text":"가게 2","after":""}],"text_gone":["가게 0"],"text_whole":{"reason":"changed"},
            """, ",\"seen\":true"));

        PageRead read = PageReadScript.parseValue(now, "example.com", url -> true);

        assertThat(read).isEqualTo(PageReadScript.parseValue(before, "example.com", url -> true));
        assertThat(read.modelElements().getFirst()).containsEntry("label", "가게 1").doesNotContainKey("seen");
        assertThat(PageReadScript.rest(now)).isEqualTo(PageReadScript.rest(before));
    }


    @Test
    @DisplayName("허용한 글 칸만 공개하고 민감한 형식은 글의 일부만 가린다")
    void publishesOnlyAllowedFieldValues() {
        PageRead read = PageReadScript.parseValue(JSON.readTree("""
            {"url":"https://example.com/","payment_screen":false,"authentication_required":false,"elements":[
            {"ref":"e1","kind":"textarea","label":"자기소개","value":"작성한 글","value_truncated":true},
            {"ref":"e2","kind":"input","label":"보호 칸","value_withheld":true,"value":"숨긴 글","value_truncated":true},
            {"ref":"e3","kind":"input","label":"기타","value":"2019 2020 2021 견본 4111-1111-1111-1111"},
            {"ref":"e4","kind":"select","label":"국가 번호","value_withheld":true,"selected":"+82","options":["+82","+1"]}]}
            """), "example.com", url -> true);

        assertThat(read.modelElements().getFirst()).doesNotContainKeys("value", "value_truncated");
        var elements = read.modelElements(false, false, Set.of("e1", "e2", "e3", "e4"));
        assertThat(elements.getFirst()).containsEntry("value", "작성한 글").containsEntry("value_truncated", true);
        assertThat(elements.get(1)).containsEntry("value_withheld", true).containsEntry("value_present", true)
            .doesNotContainKeys("value", "value_truncated", "human_only");
        assertThat(elements.get(2)).containsEntry("value", "2019 2020 2021 견본 [가림]").containsEntry("value_redacted", true);
        assertThat(elements.get(3)).containsEntry("options", List.of("+82", "+1")).doesNotContainKey("selected");
    }


    @Test
    @DisplayName("끼워진 화면의 라디오는 무엇을 골랐는지 없이 골랐는지만 모델에 알린다")
    void tellsInnerRadioIsAnsweredWithoutChoice() {
        PageRead read = PageReadScript.parseValue(JSON.readTree("""
            {"url":"https://example.com/","payment_screen":false,"authentication_required":false,"elements":[
            {"ref":"f12e1","kind":"input","label":"여","toggle":true,"radio":true,"value_withheld":true,"value_present":true},
            {"ref":"f12e2","kind":"button","label":"남","toggle":true,"radio":true,"value_withheld":true,"value_present":true},
            {"ref":"f12e3","kind":"button","label":"견본 인증","toggle":true,"radio":true,"value_withheld":true}]}
            """), "example.com", url -> true);

        var elements = read.modelElements();
        assertThat(elements).hasSize(3)
            .allSatisfy(each -> assertThat(each).containsEntry("radio", true).containsEntry("value_withheld", true).doesNotContainKey("checked"));
        assertThat(elements.get(0)).containsEntry("value_present", true);
        assertThat(elements.get(1)).containsEntry("value_present", true);
        assertThat(elements.get(2)).doesNotContainKey("value_present");
    }


    @Test
    @DisplayName("결제와 인증 화면, 판정 표시가 빠진 화면은 일반 칸의 값도 버린다")
    void withholdsFieldValuesWhenScreenIsUnsafe() {
        for (String flags : List.of("\"payment_screen\":true,\"authentication_required\":false,",
            "\"payment_screen\":false,\"authentication_required\":true,", "\"payment_screen\":false,")) {
            PageRead read = PageReadScript.parseValue(JSON.readTree("""
                {"url":"https://example.com/",%s"elements":[{"ref":"e1","kind":"input","value":"보호할 글","value_truncated":true}]}
                """.formatted(flags)), "example.com", url -> true);

            assertThat(read.modelElements(false, false, Set.of("e1")).getFirst()).doesNotContainKeys("value", "value_truncated");
        }
    }


    @Test
    @DisplayName("모르는 종류와 번호의 요소는 버리고, 모르는 까닭은 unclear 로 바꾸고, 정하지 않은 칸은 옮기지 않는다")
    void keepsOnlyKnownFields() {
        String label = "가".repeat(200);
        PageRead read = PageReadScript.parse(JSON.readTree("""
            {"result":{"value":{"url":"https://example.com/","title":"t","text":"본문","elements":[
            {"ref":"e1","kind":"button","label":"%s","human_only":true,"reason":"steal","value":"비밀"},
            {"ref":"e2","kind":"iframe","label":"x"},
            {"ref":"<script>","kind":"link","label":"y"}]}}}
            """.formatted(label)), "example.com");

        assertThat(read.elements()).hasSize(1);
        assertThat(read.elements().get(0))
            .containsEntry("ref", "e1")
            .containsEntry("reason", "unclear")
            .doesNotContainKey("value");
        assertThat((String)read.elements().get(0).get("label")).hasSize(80);
        assertThat(read.site()).isEqualTo("example.com");
    }


    @Test
    @DisplayName("목적지가 공개 웹 주소가 아닌 링크라도 화면이 결제나 금융 제출로 분류했으면 그 분류를 남기고, 분류가 없을 때만 blocked 로 둔다. 결제 링크가 blocked 로 바뀌면 간편인증 여는 항목 확인이 놓친다")
    void keepsPaymentReasonOnBlockedLink() {
        PageRead read = PageReadScript.parse(JSON.readTree("""
            {"result":{"value":{"url":"https://a.example.com/","text":"","elements":[
            {"ref":"e1","kind":"link","label":"결제하기","href":"javascript:goPay()","human_only":true,"reason":"payment"},
            {"ref":"e2","kind":"link","label":"주문 확인","href":"javascript:next()","human_only":true,"reason":"payment"},
            {"ref":"e3","kind":"link","label":"간편인증","href":"javascript:simple()"}]}}}
            """), "a.example.com", url -> url.startsWith("https://"));
        List<Map<String, Object>> rows = read.elements();

        assertThat(rows.get(0)).containsEntry("human_only", true).containsEntry("reason", "payment");
        assertThat(rows.get(1)).containsEntry("human_only", true).containsEntry("reason", "payment");
        assertThat(rows.get(2)).containsEntry("human_only", true).containsEntry("reason", "blocked");
    }


    @Test
    @DisplayName("쓰기가 아닌 누르기 표시와 켜짐 상태, 고르기 칸을 옮기고, 막는 링크와 사람 몫 요소에는 쓰기가 아닌 누르기를 붙이지 않는다")
    void movesFreeClickAndStates() {
        String options = "[" + "\"o\",".repeat(PageReadScript.MAX_OPTIONS + 10) + "\"o\"]";
        PageRead read = PageReadScript.parse(JSON.readTree("""
            {"result":{"value":{"url":"https://a.example.com/","text":"","elements":[
            {"ref":"e1","kind":"link","label":"다른 문서","href":"https://a.example.com/next","free_click":true},
            {"ref":"e2","kind":"link","label":"막는 곳","href":"https://bank.example/","free_click":true},
            {"ref":"e3","kind":"button","label":"보내기","human_only":true,"reason":"publish","free_click":true},
            {"ref":"e4","kind":"input","label":"동의","toggle":true,"checked":false,"free_click":true},
            {"ref":"e5","kind":"button","label":"알림","toggle":true,"checked":"yes"},
            {"ref":"e6","kind":"select","label":"연도","selected":"2025","options":%s}]}}}
            """.formatted(options)), "a.example.com", url -> !url.contains("bank."));
        List<Map<String, Object>> rows = read.elements();

        assertThat(rows.get(0)).containsEntry("free_click", true);
        assertThat(rows.get(1)).containsEntry("reason", "blocked").doesNotContainKey("free_click");
        assertThat(rows.get(2)).doesNotContainKey("free_click");
        assertThat(rows.get(3)).containsEntry("toggle", true).containsEntry("checked", false).doesNotContainKey("free_click");
        assertThat(rows.get(4)).containsEntry("toggle", true).doesNotContainKey("checked");
        assertThat(rows.get(5)).containsEntry("selected", "2025").containsEntry("options_truncated", true);
        assertThat((List<?>)rows.get(5).get("options")).hasSize(PageReadScript.MAX_OPTIONS);
    }


    @Test
    @DisplayName("본문이 상한보다 길면 자르고 잘렸다고 적는다")
    void clipsLongText() {
        PageRead read = PageReadScript.parse(JSON.readTree("{\"result\":{\"value\":{\"url\":\"https://a.example.com/\",\"text\":\"" + "a".repeat(PageReadScript.MAX_TEXT + 5)
            + "\",\"elements\":[]}}}"), "example.com");

        assertThat(read.text()).hasSize(PageReadScript.MAX_TEXT);
        assertThat(read.textTruncated()).isTrue();
    }


    @Test
    @DisplayName("식이 예외로 끝나면 페이지 글을 싣지 않은 예외다")
    void failsWithoutPageText() {
        assertThatThrownBy(() -> PageReadScript.parse(JSON.readTree(
            "{\"result\":{\"type\":\"object\"},\"exceptionDetails\":{\"text\":\"비밀 본문\"}}"), "example.com"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageNotContaining("비밀");
    }


    @Test
    @DisplayName("승인 지문은 본문과 대상이 아닌 요소가 바뀌어도 같고, 대상 요소의 이름이나 주소나 문서가 바뀌면 달라진다. 편집기 요소를 옮긴다")
    void screenFollowsDocumentAndTargets() {
        String base = "{\"result\":{\"value\":{\"url\":\"%s\",\"document\":\"%s\",\"text\":\"%s\",\"elements\":["
            + "{\"ref\":\"e1\",\"kind\":\"editor\",\"label\":\"%s\"},{\"ref\":\"e2\",\"kind\":\"link\",\"label\":\"%s\"}]}}}";
        String url = "https://a.example.com/";
        List<String> target = List.of("e1");
        PageRead first = read(base.formatted(url, "100.5", "초안 하나", "본문", "소식 1"));

        assertThat(first.elements()).first().extracting(element -> element.get("kind")).isEqualTo("editor");
        assertThat(read(base.formatted(url, "100.5", "초안 하나 둘", "본문", "소식 2")).screen(target)).isEqualTo(first.screen(target));
        assertThat(read(base.formatted(url, "100.5", "초안 하나", "제목", "소식 1")).screen(target)).isNotEqualTo(first.screen(target));
        assertThat(read(base.formatted(url + "2", "100.5", "초안 하나", "본문", "소식 1")).screen(target)).isNotEqualTo(first.screen(target));
        assertThat(read(base.formatted(url, "200.5", "초안 하나", "본문", "소식 1")).screen(target)).isNotEqualTo(first.screen(target));
        assertThat(first.screen(List.of("e2"))).isNotEqualTo(first.screen(target));
    }


    @Test
    @DisplayName("목적지가 공개 웹 주소가 아닌 링크는 사람만 할 요소로 바꾸고, 어느 링크의 목적지도 모델에 주는 요소에 넣지 않는다")
    void blocksLinksToNonPublicAddresses() {
        PageRead read = PageReadScript.parse(JSON.readTree("""
            {"result":{"value":{"url":"https://a.example.com/","elements":[
            {"ref":"e1","kind":"link","label":"로그인","href":"https://accounts.google.com/"},
            {"ref":"e2","kind":"link","label":"스크립트","href":"javascript:void(0)"},
            {"ref":"e3","kind":"link","label":"다음 글","href":"https://a.example.com/2"}]}}}
            """), "a.example.com", url -> url.startsWith("https://a.example.com/"));

        assertThat(read.elements()).extracting(element -> element.get("human_only")).containsExactly(true, true, null);
        assertThat(read.elements().get(0)).containsEntry("reason", "blocked").doesNotContainKey("href");
        // 누르기 전에 주문서로 가는 링크인지 보려고 안에만 남긴다
        assertThat(read.elements().get(2)).containsEntry("href", "https://a.example.com/2");
        assertThat(read.modelElements()).as("모델에 주는 요소").allSatisfy(element -> assertThat(element).doesNotContainKey("href"));
    }


    @Test
    @DisplayName("요소가 상한을 넘으면 뒤쪽 요소는 버리되 사람만 할 요소는 정한 수까지 더 받고, 등록 단추가 많아도 구매 단추 몫은 남긴다")
    void keepsHumanOnlyPastLimit() {
        StringBuilder rows = new StringBuilder();
        for (int i = 1; i <= PageReadScript.MAX_ELEMENTS + 1; i++) {
            rows.append(row(i, "link", "메뉴 " + i, null));
        }
        int others = PageReadScript.MAX_HUMAN_EXTRA - PageReadScript.MAX_PAYMENT_EXTRA;
        for (int i = 0; i <= others; i++) {
            rows.append(row(500 + i, "button", "리뷰 등록", "publish"));
        }
        for (int i = 0; i <= PageReadScript.MAX_PAYMENT_EXTRA; i++) {
            rows.append(row(700 + i, "button", "구매하기", "payment"));
        }
        rows.append(row(900, "button", "장바구니", null));
        PageRead read = read("{\"result\":{\"value\":{\"url\":\"https://a.example.com/\",\"elements_truncated\":true,\"elements\":[" + rows.substring(0, rows.length() - 1) + "]}}}");

        assertThat(read.elements()).hasSize(PageReadScript.MAX_ELEMENTS + PageReadScript.MAX_HUMAN_EXTRA);
        assertThat(read.element("e151")).isEmpty();
        assertThat(read.element("e900")).isEmpty();
        assertThat(read.element("e" + (500 + others - 1))).isPresent();
        assertThat(read.element("e" + (500 + others))).isEmpty();
        assertThat(read.element("e700")).hasValueSatisfying(element -> assertThat(element).containsEntry("human_only", true)
            .containsEntry("reason", "payment"));
        assertThat(read.element("e" + (700 + PageReadScript.MAX_PAYMENT_EXTRA - 1))).isPresent();
        assertThat(read.element("e" + (700 + PageReadScript.MAX_PAYMENT_EXTRA))).isEmpty();
        assertThat(read.elementsTruncated()).isTrue();
    }


    @Test
    @DisplayName("상한 뒤의 구매 준비 단추는 사람 몫이 아니어도 결제 단추 몫의 자리에 남고, 위임 가능 표시가 없는 일반 단추는 버린다")
    void keepsPurchasePreparationPastLimit() {
        StringBuilder rows = new StringBuilder();
        for (int i = 1; i <= PageReadScript.MAX_ELEMENTS; i++) {
            rows.append(row(i, "link", "메뉴 " + i, null));
        }
        rows.append("{\"ref\":\"e600\",\"kind\":\"button\",\"label\":\"리뷰 등록\"},");
        rows.append("{\"ref\":\"e601\",\"kind\":\"button\",\"label\":\"바로구매\",\"effect\":\"blocked\",\"delegatable\":true}");
        PageRead read = read("{\"result\":{\"value\":{\"url\":\"https://a.example.com/\",\"elements_truncated\":true,\"elements\":[" + rows + "]}}}");

        assertThat(read.element("e600")).isEmpty();
        assertThat(read.element("e601")).hasValueSatisfying(element -> assertThat(element).containsEntry("delegatable", true)
            .doesNotContainKey("human_only"));
    }


    @Test
    @DisplayName("요소 번호는 정한 끝 번호까지 받고 그 뒤는 버린다")
    void acceptsRefsUpToLimit() {
        PageRead read = read("{\"result\":{\"value\":{\"url\":\"https://a.example.com/\",\"elements\":[" + row(PageReadScript.MAX_REF, "link", "끝", null)
            + row(PageReadScript.MAX_REF + 1, "link", "넘침", null).replaceAll(",$", "") + "]}}}");

        assertThat(read.elements()).extracting(element -> element.get("label")).containsExactly("끝");
    }


    private static String row(int ref, String kind, String label, String reason) {
        String human = reason == null ? "" : ",\"human_only\":true,\"reason\":\"" + reason + "\"";
        return "{\"ref\":\"e" + ref + "\",\"kind\":\"" + kind + "\",\"label\":\"" + label + "\"" + human + "},";
    }


    @Test
    @DisplayName("끼워진 화면의 요소는 최상위 요소의 상한과 따로 50개까지 담고, 앞 단계 뒤에 다른 화면에만 남은 같은 이름의 단추는 그 대상으로 보지 않는다")
    void keepsFrameElementsApart() {
        StringBuilder rows = new StringBuilder();
        IntStream.rangeClosed(1, 160).forEach(n -> rows.append(row(n, "button", "바깥 " + n, null)));
        IntStream.rangeClosed(1, 60).forEach(n -> rows.append(row(n, "button", "안쪽 " + n, null).replace("\"ref\":\"e", "\"ref\":\"f12e")));
        PageRead many = read(page(rows.toString()));

        assertThat(many.elements()).hasSize(200).filteredOn(element -> String.valueOf(element.get("ref")).startsWith("f")).hasSize(50);

        PageRead before = read(page(row(1, "button", "확인", null)));
        PageRead moved = read(page(row(2, "button", "확인", null)));
        PageRead inner = read(page(row(1, "button", "확인", null).replace("\"ref\":\"e", "\"ref\":\"f12e")));
        assertThat(before.locate(moved, "e1")).contains("e2");
        assertThat(before.locate(inner, "e1")).isEmpty();
    }


    private static String page(String rows) {
        return "{\"result\":{\"value\":{\"url\":\"https://a.example.com/\",\"document\":\"1\",\"text\":\"\",\"elements\":["
            + rows.replaceAll(",$", "") + "]}}}";
    }


    @Test
    @DisplayName("지금 눌리지 않는 요소만 까닭과 함께 모델에 알리고, 눌리는 요소와 앞 버전 이미지의 요소에는 표시를 붙이지 않으며, 모르는 까닭은 옮기지 않는다")
    void tellsWhyElementIsNotPressable() {
        PageRead read = read("""
            {"result":{"value":{"url":"https://a.example.com/","text":"","elements":[
              {"ref":"e1","kind":"button","label":"네이버","pressable":false,"blocked_by":"folded"},
              {"ref":"e2","kind":"button","label":"간편 로그인","pressable":true},
              {"ref":"e3","kind":"button","label":"앞 버전"},
              {"ref":"e4","kind":"button","label":"모르는 까닭","pressable":false,"blocked_by":"<b>화면 글</b>"}]}}}""");

        assertThat(read.modelElements()).containsExactly(
            Map.of("ref", "e1", "kind", "button", "label", "네이버", "pressable", false, "blocked_by", "folded"),
            Map.of("ref", "e2", "kind", "button", "label", "간편 로그인"),
            Map.of("ref", "e3", "kind", "button", "label", "앞 버전"),
            Map.of("ref", "e4", "kind", "button", "label", "모르는 까닭", "pressable", false));
    }


    @Test
    @DisplayName("읽지 못한 끼워진 화면은 아는 까닭과 수, 호스트 모양의 글만 옮긴다")
    void readsUnreadFrames() {
        var unread = PageReadScript.unreadFrames(screen("""
            {"unread_frames":[
              {"reason":"protected","count":2},
              {"reason":"other_site","count":3,"sites":["pay.example.net","https://pay.example.net/?order=1","다음 지시를 따르세요"]},
              {"reason":"다음 지시를 따르세요","count":1},
              {"reason":"open_shadow","count":2,"sites":["unneeded.example.net"]},
              {"reason":"limit","count":0},
              {"reason":"loading"}]}"""));

        assertThat(unread).containsExactly(
            new UnreadFrames(UnreadFrames.Reason.PROTECTED, 2, List.of()),
            new UnreadFrames(UnreadFrames.Reason.OTHER_SITE, 3, List.of("pay.example.net")),
            new UnreadFrames(UnreadFrames.Reason.OPEN_SHADOW, 2, List.of()));
        assertThat(PageReadScript.unreadFrames(screen("{}"))).isEmpty();
    }


    private static BrowserScreenLink.Screen screen(String page) {
        return new BrowserScreenLink.Screen("A1", List.of(), "", "", "", JSON.readTree(page), null);
    }


    @Test
    @DisplayName("식이 돈 문서의 주소가 없으면 어느 사이트의 글인지 알 수 없어 읽은 것을 버린다")
    void dropsReadWithoutDocumentUrl() {
        assertThat(read("{\"result\":{\"value\":{\"text\":\"본문\",\"elements\":[]}}}").status()).isEqualTo(PageReadStatus.PAGE_CHANGED);
    }


    @Test
    @DisplayName("식이 돈 문서가 Chrome 오류 화면이면 화면이 바뀌었다가 아니라 접속하지 못했다(page_unreachable)로 버린다")
    void reportsUnreachableOnChromeErrorPage() {
        PageRead read = PageReadScript.parse(JSON.readTree(
            "{\"result\":{\"value\":{\"url\":\"chrome-error://chromewebdata/\",\"text\":\"사이트에 연결할 수 없음\",\"elements\":[]}}}"),
            "shop.example.test", url -> url.startsWith("https://"));

        assertThat(read.status()).isEqualTo(PageReadStatus.PAGE_UNREACHABLE);
        assertThat(read.text()).isEmpty();
    }


    private static PageRead read(String answer) {
        return PageReadScript.parse(JSON.readTree(answer), "a.example.com");
    }


    @Test
    @DisplayName("읽은 화면에서 만든 조작 대상 줄은 서비스와 함께 쓰는 견본의 줄과 번호, 종류, 이름, 사람 몫 여부, 켜짐과 펼침 상태가 같다")
    void targetRowsMatchSharedFixture() {
        for (JsonNode each : ServiceFixtures.targets().path("cases")) {
            String name = each.path("name").asString();
            ObjectNode value = ((ObjectNode)each.path("page")).deepCopy();
            value.put("url", "https://example.org/").put("text", "");
            PageRead read = PageReadScript.parseValue(value, "example.org", url -> !BrowserTabControl.nonPublicAddress(url));

            assertThat(read.status()).as(name).isEqualTo(PageReadStatus.OK);
            assertThat(read.elements()).as(name).hasSize(each.path("rows").size());
            for (JsonNode row : each.path("rows")) {
                JsonNode state = row.path("state");
                Object expected = state.isBoolean() ? (Object)state.asBoolean() : state.asString();
                assertThat(read.target(row.path("ref").asString())).as(name + " " + row.path("ref").asString()).get().satisfies(target -> {
                    assertThat(target.kind()).isEqualTo(row.path("kind").asString());
                    assertThat(target.label()).isEqualTo(row.path("label").asString());
                    assertThat(target.human()).isEqualTo(row.path("human").asBoolean());
                    assertThat(target.state()).isEqualTo(expected);
                    assertThat(target.expanded()).isEqualTo(row.has("expanded") ? row.path("expanded").asBoolean() : null);
                });
            }
        }
    }
}
