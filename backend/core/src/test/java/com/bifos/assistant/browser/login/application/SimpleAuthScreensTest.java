package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserWorkPages;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequested;
import com.bifos.assistant.browser.login.domain.type.SimpleAuthWatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserAgentTabs;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.FakeCdp;
import com.bifos.assistant.browser.application.FakeLoginLink;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthEntry;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequest;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthVerdict;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * 간편인증 카드의 화면 일을 가짜 CDP 로 본다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」). 카드 요청 판정, 값을 넣는
 * 경계, 끝 판정, 칸 비우기다. 값은 모두 지어낸 것이다.
 */
@DisplayName("간편인증 화면")
class SimpleAuthScreensTest {

    private static final Long OWNER = 7L;
    private static final URI CDP = URI.create("http://192.0.2.10:9999");
    private static final String PAGE = "https://auth.example.com/simple";
    private static final String TAB = "AUTH1";
    private static final String NAME = "가짜이름";
    private static final String PHONE = "01000001234";
    private static final String SECRET_BACK = "fake-rrn-back-0000000";
    private static final String CARRIER = "가짜통신";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final FakeCdp cdp = new FakeCdp();

    private final FakeLoginLink service = new FakeLoginLink();
    private final List<String> typed = new ArrayList<>();
    private final List<String> chosen = new ArrayList<>();
    private final List<String> cleared = new ArrayList<>();
    private List<LoginScreenDigest.Element> elements = List.of();
    /** 누를 때마다 차례로 바뀔 화면이다. */
    private final List<List<LoginScreenDigest.Element>> afterClicks = new ArrayList<>();
    private List<Integer> authFields;
    private String url = PAGE;
    private double origin = 1001;
    /** 서버가 대신 누른 여는 항목이다. 열쇠는 누를 때의 문서 주소다. */
    private final Map<String, SimpleAuthPlan.Target> pressedEntries = new HashMap<>();
    private SimpleAuthScreens screens;


    private static LoginScreenDigest.Element input(int n, String type, String label, int form) {
        return new LoginScreenDigest.Element(n, "input", type, "", label, "", "", "", form, "", false);
    }


    private static LoginScreenDigest.Element select(int n, String label, int form) {
        return new LoginScreenDigest.Element(n, "select", "", "", label, "", "", "", form, "", false);
    }


    private static LoginScreenDigest.Element button(int n, String label) {
        return new LoginScreenDigest.Element(n, "button", "button", "", label, "", "", "", -1, "", false);
    }


    /** 앱 둘, 이름, 휴대폰, 주민등록번호 뒷자리, 통신사, 요청 단추가 있는 화면이다. 요소 번호 {@code e<N>} 은 요약 번호 N-1 이다. */
    private static List<LoginScreenDigest.Element> simpleAuthPage() {
        return List.of(button(0, "가짜톡"), button(1, "가짜패스"), input(2, "text", "이름", 0), input(3, "tel", "휴대폰 번호", 0),
            input(4, "password", "주민등록번호 뒷자리", 0), select(5, "통신사", 0), button(6, "인증 요청"));
    }


    private static SimpleAuthRequest request() {
        return new SimpleAuthRequest(List.of("e1", "e2"), List.of(new SimpleAuthRequest.Field("e3", "name"), new SimpleAuthRequest.Field("e4", "phone"),
            new SimpleAuthRequest.Field("e5", "rrn_back"), new SimpleAuthRequest.Field("e6", "carrier")), "e7", null);
    }


    private static SimpleAuthValues values() {
        Map<String, byte[]> values = new LinkedHashMap<>();
        values.put("name", NAME.getBytes(StandardCharsets.UTF_8));
        values.put("phone", PHONE.getBytes(StandardCharsets.UTF_8));
        values.put("rrn_back", SECRET_BACK.getBytes(StandardCharsets.UTF_8));
        values.put("carrier", CARRIER.getBytes(StandardCharsets.UTF_8));
        return new SimpleAuthValues(values);
    }


    @BeforeEach
    void setUp() {
        BrowserTabControl tabs = mock(BrowserTabControl.class);
        UserBrowser browser = UserBrowser.create(OWNER, "p7", Instant.parse("2026-12-05T00:00:00Z"));
        ReflectionTestUtils.setField(browser, "id", 11L);
        when(tabs.running(OWNER)).thenReturn(Optional.of(new RunningBrowser(browser, CDP)));
        BrowserLoginDriver driver = new BrowserLoginDriver(tabs, cdp, cdp, new BrowserLoginHold(), new BrowserUsage(),
            new BrowserAgentTabs(cdp, Clock.systemUTC()), new BrowserWorkPages(),
            new LoginReads(tabs, new BrowserUsage(), new BrowserLoginHold(), service, mock(BrowserScreenLink.class)), service);
        // 인증 창 닫기는 브라우저 서비스의 닫기다. CDP 대역의 탭 표에서 뺀다
        service.handler = (action, request) -> {
            if (action != BrowserLoginLink.Action.CLOSE) {
                return null;
            }
            String tab = String.valueOf(request.get("tabId"));
            if (cdp.pages.removeIf(page -> page.id().equals(tab))) {
                cdp.closed.add(tab);
            }
            return Map.of("closed", true);
        };
        screens = new SimpleAuthScreens(driver, (userId, tab, at) -> Optional.ofNullable(pressedEntries.get(at)));
        screens.timing(Duration.ofMillis(5), Duration.ofMillis(100));
        cdp.responses.put("Page.getFrameTree", "{\"frameTree\":{\"frame\":{\"id\":\"F1\"}}}");
        cdp.responses.put("Page.createIsolatedWorld", "{\"executionContextId\":7}");
        cdp.pages.add(new CdpTarget(TAB, "", PAGE));
        cdp.onSend = this::answer;
    }


    /** 화면 요약, 선택지, 요소 찾기, 초점, 고르기, 비우기 식에 지금 요소로 답한다. */
    private void answer() {
        FakeCdp.Sent last = cdp.sent.getLast();
        if (last.method().equals("Input.insertText")) {
            typed.add(String.valueOf(last.params().get("text")));
        }
        if (last.method().equals("Input.dispatchMouseEvent") && "mouseReleased".equals(last.params().get("type")) && !afterClicks.isEmpty()) {
            elements = afterClicks.removeFirst();
        }
        if (!last.method().equals("Runtime.evaluate")) {
            return;
        }
        String expression = String.valueOf(last.params().get("expression")).strip();
        String command = expression.substring(expression.lastIndexOf("})(") + 3, expression.length() - 1);
        Map<?, ?> parsed = "null".equals(command) ? Map.of() : JSON.readValue(command, HashMap.class);
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("top", true);
        state.put("timeOrigin", origin);
        state.put("url", url);
        state.put("ok", true);
        state.put("focused", true);
        state.put("x", 10);
        state.put("y", 20);
        state.put("texts", List.of());
        List<Map<String, Object>> rows = new ArrayList<>();
        for (LoginScreenDigest.Element element : elements) {
            rows.add(Map.of("n", element.n(), "tag", element.tag(), "type", element.type(), "label", element.label(), "form", element.form(), "name", element.name()));
        }
        state.put("elements", rows);
        if (parsed.containsKey("authRefs")) {
            state.put("authFields", authFields != null ? authFields : elements.stream().filter(el -> el.form() == 0).map(LoginScreenDigest.Element::n).toList());
        }
        List<Map<String, Object>> refs = new ArrayList<>();
        if (parsed.get("refs") instanceof List<?> wanted) {
            for (Object ref : wanted) {
                int n = Integer.parseInt(String.valueOf(ref).substring(1)) - 1;
                refs.add(Map.of("ref", ref, "n", n < elements.size() ? n : -1));
            }
        }
        state.put("refs", refs);
        Object op = parsed.get("op");
        if ("options".equals(op)) {
            Map<String, Object> options = new LinkedHashMap<>();
            ((List<?>)parsed.get("ns")).forEach(n -> options.put(String.valueOf(n), List.of(CARRIER, "다른통신")));
            state.put("options", options);
        }
        if ("locate".equals(op) || "focus".equals(op) || "choose".equals(op)) {
            int n = ((Number)parsed.get("n")).intValue();
            state.put("ok", n < elements.size() && elements.get(n).label().equals(parsed.get("label")));
        }
        if ("choose".equals(op)) {
            chosen.add(String.valueOf(parsed.get("option")));
        }
        if ("clear".equals(op)) {
            cleared.add(String.valueOf(parsed.get("ns")));
        }
        cdp.responses.put("Runtime.evaluate", JSON.writeValueAsString(Map.of("result", Map.of("value", state))));
    }


    private SimpleAuthPlan plan() {
        elements = simpleAuthPage();
        return screens.judge(OWNER, TAB, request()).plan();
    }


    private static LoginTab tab() {
        return new LoginTab(TAB, "auth.example.com", null);
    }


    @Test
    @DisplayName("앱과 칸, 요청 단추가 화면의 요소이고 종류가 맞으면 카드로 받고, 이름과 선택지는 화면 글로 채운다")
    void judgesCardFromScreenElements() {
        elements = simpleAuthPage();

        SimpleAuthVerdict verdict = screens.judge(OWNER, TAB, request());

        assertThat(verdict.kind()).isEqualTo(SimpleAuthVerdict.Kind.CARD);
        assertThat(verdict.site()).isEqualTo("example.com");
        assertThat(verdict.plan().host()).isEqualTo("auth.example.com");
        assertThat(verdict.plan().apps()).extracting(SimpleAuthPlan.Target::label).containsExactly("가짜톡", "가짜패스");
        assertThat(verdict.plan().fields()).extracting(SimpleAuthPlan.Field::kind).containsExactly("name", "phone", "rrn_back", "carrier");
        assertThat(verdict.plan().fields().get(3).options()).containsExactly(CARRIER, "다른통신");
        assertThat(verdict.plan().submit().label()).isEqualTo("인증 요청");
    }


    @Test
    @DisplayName("비서가 짚은 여는 항목을 그 탭에서 읽어 주소와 서명, 화면 이름표로 바꾸고, 글자 칸이거나 화면에 없는 번호이거나 https 가 아닌 화면이면 빈 값이다")
    void readsEntryToPress() {
        elements = List.of(button(0, "아이디 로그인"), button(1, "간편인증"), input(2, "text", "검색", -1));

        SimpleAuthEntry entry = screens.entry(OWNER, TAB, "e2").orElseThrow();

        assertThat(entry.url()).isEqualTo(PAGE);
        assertThat(entry.target().label()).isEqualTo("간편인증");
        assertThat(entry.target().signature()).contains("button", "간편인증");
        assertThat(entry.toString()).doesNotContain("간편인증");
        assertThat(screens.entry(OWNER, TAB, "e3")).as("글자 칸").isEmpty();
        assertThat(screens.entry(OWNER, TAB, "e9")).as("없는 번호").isEmpty();
        url = "http://auth.example.com/simple";
        assertThat(screens.entry(OWNER, TAB, "e2")).as("https 아님").isEmpty();
    }


    @Test
    @DisplayName("서버가 이 탭의 이 주소에서 대신 누른 여는 항목이 있으면 비서가 여는 항목을 적지 않아도 그 항목을 카드의 여는 항목으로 쓰고, 다른 주소의 화면에서는 쓰지 않는다")
    void usesPressedEntryAsOpener() {
        SimpleAuthPlan.Target pressed = new SimpleAuthPlan.Target("button\nbutton\n\n\n\n간편인증\n1", "간편인증");
        pressedEntries.put(PAGE, pressed);
        elements = simpleAuthPage();

        assertThat(screens.judge(OWNER, TAB, request()).plan().entry()).isEqualTo(pressed);

        url = "https://auth.example.com/simple/form";
        assertThat(screens.judge(OWNER, TAB, request()).plan().entry()).as("누른 뒤 다른 주소로 간 화면").isNull();
    }


    @Test
    @DisplayName("칸과 같은 양식에 목록에 없는 보이는 글자 칸이 있으면 카드 대신 원격 화면이다")
    void sendsToRemoteScreenWhenFormHasUnlistedField() {
        List<LoginScreenDigest.Element> page = new ArrayList<>(simpleAuthPage());
        page.add(input(7, "text", "이메일", 0));
        elements = page;

        assertThat(screens.judge(OWNER, TAB, request()).kind()).isEqualTo(SimpleAuthVerdict.Kind.REMOTE);
    }


    @Test
    @DisplayName("양식 없는 팝업과 앱만 고르는 창은 머리 검색과 다른 로그인 칸을 제외하고 창 안의 빠진 비밀번호 칸은 원격으로 보낸다")
    void limitsFieldsToAuthLayer() {
        elements = List.of(input(0, "search", "통합검색", -1), input(1, "text", "아이디", 1), input(2, "password", "비밀번호", 1),
            button(3, "가짜톡"), input(4, "text", "이름", -1), button(5, "인증 요청"),
            new LoginScreenDigest.Element(6, "input", "password", "", "개인 정보", "", PHONE, "", -1, "", false));
        var request = new SimpleAuthRequest(List.of("e4"), List.of(new SimpleAuthRequest.Field("e5", "name")), "e6", null);
        authFields = List.of(4);
        assertThat(screens.judge(OWNER, TAB, request).kind()).isEqualTo(SimpleAuthVerdict.Kind.CARD);
        authFields = List.of();
        assertThat(screens.judge(OWNER, TAB, new SimpleAuthRequest(List.of("e4"), List.of(), "e6", null)).kind()).isEqualTo(SimpleAuthVerdict.Kind.CARD);
        authFields = List.of(4, 6);
        var remote = screens.judge(OWNER, TAB, request);
        assertThat(remote.kind()).isEqualTo(SimpleAuthVerdict.Kind.REMOTE);
        assertThat(remote.reason()).isEqualTo("unlisted_field type=password name=other").doesNotContain(PHONE, "개인 정보");
        authFields = List.of(4, 999);
        assertThat(screens.judge(OWNER, TAB, request).reason()).isEqualTo("incomplete_fields");
    }


    @Test
    @DisplayName("다른 양식의 글자 칸(사이트 검색 칸)은 카드 판정을 막지 않는다")
    void ignoresFieldsOfOtherForms() {
        List<LoginScreenDigest.Element> page = new ArrayList<>(simpleAuthPage());
        page.add(input(7, "search", "검색", 3));
        elements = page;

        assertThat(screens.judge(OWNER, TAB, request()).kind()).isEqualTo(SimpleAuthVerdict.Kind.CARD);
    }


    @Test
    @DisplayName("비밀번호 칸을 주민등록번호 뒷자리가 아닌 종류로 적으면 원격 화면이다")
    void sendsSecretFieldOfOtherKindToRemoteScreen() {
        elements = simpleAuthPage();
        SimpleAuthRequest wrong = new SimpleAuthRequest(List.of("e1"), List.of(new SimpleAuthRequest.Field("e3", "name"),
            new SimpleAuthRequest.Field("e4", "phone"), new SimpleAuthRequest.Field("e5", "birth"), new SimpleAuthRequest.Field("e6", "carrier")), "e7", null);

        assertThat(screens.judge(OWNER, TAB, wrong).kind()).isEqualTo(SimpleAuthVerdict.Kind.REMOTE);
    }


    @Test
    @DisplayName("화면에 없는 요소이거나 글자 칸을 앱으로 적었거나 같은 종류를 두 번 적으면 카드를 내지 않는다")
    void rejectsElementsThatDoNotFit() {
        elements = simpleAuthPage();

        SimpleAuthRequest missing = new SimpleAuthRequest(List.of("e1"), List.of(new SimpleAuthRequest.Field("e9", "name")), "e7", null);
        SimpleAuthRequest fieldAsApp = new SimpleAuthRequest(List.of("e3"), List.of(new SimpleAuthRequest.Field("e4", "phone")), "e7", null);
        SimpleAuthRequest twice = new SimpleAuthRequest(List.of("e1"), List.of(new SimpleAuthRequest.Field("e3", "name"),
            new SimpleAuthRequest.Field("e4", "name")), "e7", null);

        assertThat(screens.judge(OWNER, TAB, missing).kind()).isEqualTo(SimpleAuthVerdict.Kind.INVALID);
        assertThat(screens.judge(OWNER, TAB, fieldAsApp).kind()).isEqualTo(SimpleAuthVerdict.Kind.INVALID);
        assertThat(screens.judge(OWNER, TAB, twice).kind()).isEqualTo(SimpleAuthVerdict.Kind.INVALID);
    }


    @Test
    @DisplayName("https 가 아니거나 내부 주소인 화면은 카드를 내지 않는다")
    void blocksNonHttpsAndInternalAddress() {
        elements = simpleAuthPage();

        url = "http://auth.example.com/simple";
        assertThat(screens.judge(OWNER, TAB, request()).kind()).isEqualTo(SimpleAuthVerdict.Kind.BLOCKED);
        url = "https://10.0.0.5/simple";
        assertThat(screens.judge(OWNER, TAB, request()).kind()).isEqualTo(SimpleAuthVerdict.Kind.BLOCKED);
    }


    @Test
    @DisplayName("인증 탭에서 앱을 누르고 칸에 넣고 고른 뒤 요청 단추를 누른다")
    void pressesAppFillsFieldsAndRequests() {
        SimpleAuthPlan plan = plan();

        Optional<SimpleAuthRequested> requested = screens.request(OWNER, tab(), plan, "가짜패스", values());

        assertThat(requested).isPresent();
        assertThat(typed).containsExactly(NAME, PHONE, SECRET_BACK);
        assertThat(chosen).containsExactly(CARRIER);
        assertThat(cdp.sent("Input.dispatchMouseEvent")).hasSize(4);
    }


    @Test
    @DisplayName("본인 정보 칸 없이 앱만 고르고 요청하는 화면도 카드로 받아 앱과 요청 단추를 누른다")
    void requestsOnScreenWithoutFields() {
        elements = List.of(button(0, "가짜톡"), button(1, "가짜패스"), button(2, "인증 요청"));
        SimpleAuthVerdict verdict = screens.judge(OWNER, TAB, new SimpleAuthRequest(List.of("e1", "e2"), List.of(), "e3", null));
        assertThat(verdict.kind()).isEqualTo(SimpleAuthVerdict.Kind.CARD);

        Optional<SimpleAuthRequested> requested = screens.request(OWNER, tab(), verdict.plan(), "가짜패스", new SimpleAuthValues(Map.of()));

        assertThat(requested).isPresent();
        assertThat(typed).isEmpty();
        assertThat(cdp.sent("Input.dispatchMouseEvent")).hasSize(4);
    }


    @Test
    @DisplayName("인증 탭이 판정 때와 다른 호스트면 값을 넣지 않는다")
    void doesNotFillOnOtherHost() {
        SimpleAuthPlan plan = plan();
        url = "https://other.example.com/simple";

        assertThat(screens.request(OWNER, tab(), plan, "가짜톡", values())).isEmpty();
        assertThat(typed).isEmpty();
        assertThat(chosen).isEmpty();
    }


    @Test
    @DisplayName("인증 탭이 https 가 아니거나 내부 주소면 값을 넣지 않는다")
    void doesNotFillOnNonHttpsOrInternalAddress() {
        SimpleAuthPlan plan = plan();

        url = "http://auth.example.com/simple";
        assertThat(screens.request(OWNER, tab(), plan, "가짜톡", values())).isEmpty();
        assertThat(typed).isEmpty();
    }


    @Test
    @DisplayName("요청 단추나 칸이 새 문서에서 다시 잡히지 않으면 값을 넣지 않는다")
    void doesNotFillWhenElementsAreNotFoundAgain() {
        SimpleAuthPlan plan = plan();
        elements = simpleAuthPage().subList(0, 6);

        assertThat(screens.request(OWNER, tab(), plan, "가짜톡", values())).isEmpty();
        assertThat(typed).isEmpty();
        assertThat(cdp.sent("Input.dispatchMouseEvent")).isEmpty();
    }


    @Test
    @DisplayName("간편인증 화면이 탭 전환 뒤에 있으면 여는 단추를 먼저 누르고 다시 찾아 넣는다")
    void pressesEntryBeforeFilling() {
        List<LoginScreenDigest.Element> page = new ArrayList<>(simpleAuthPage());
        page.add(button(7, "간편인증"));
        elements = page;
        SimpleAuthRequest withEntry = new SimpleAuthRequest(request().apps(), request().fields(), "e7", "e8");
        SimpleAuthPlan plan = screens.judge(OWNER, TAB, withEntry).plan();
        // 새 문서에는 여는 단추만 있고, 누르면 간편인증 화면이 나온다
        elements = List.of(button(0, "간편인증"));
        afterClicks.add(page);

        Optional<SimpleAuthRequested> requested = screens.request(OWNER, tab(), plan, "가짜톡", values());

        assertThat(requested).isPresent();
        assertThat(typed).containsExactly(NAME, PHONE, SECRET_BACK);
        assertThat(cdp.sent("Input.dispatchMouseEvent")).hasSize(6);
    }


    @Test
    @DisplayName("칸과 요청 단추가 사라지고 문서가 바뀌면 끝이고, 칸이 남았거나 문서가 그대로면 승인을 기다린다")
    void watchesForTheEnd() {
        SimpleAuthPlan plan = plan();
        SimpleAuthRequested requested = new SimpleAuthRequested(origin, PAGE);

        assertThat(screens.watch(OWNER, tab(), plan, requested)).isEqualTo(SimpleAuthWatch.WAITING);

        elements = List.of(button(0, "닫기"));
        assertThat(screens.watch(OWNER, tab(), plan, requested)).isEqualTo(SimpleAuthWatch.WAITING);

        origin = 2002;
        url = "https://auth.example.com/home";
        assertThat(screens.watch(OWNER, tab(), plan, requested)).isEqualTo(SimpleAuthWatch.DONE);

        cdp.pages.clear();
        assertThat(screens.watch(OWNER, tab(), plan, requested)).isEqualTo(SimpleAuthWatch.GONE);
    }


    @Test
    @DisplayName("비우고 닫기는 인증 탭의 글자 칸과 고를 칸을 모두 비운 뒤 탭을 닫는다")
    void clearsEveryFieldAndClosesTab() {
        elements = simpleAuthPage();

        assertThat(screens.clearAndClose(OWNER, tab())).isTrue();

        assertThat(cleared).containsExactly("[2, 3, 4, 5]");
        assertThat(cdp.closed).containsExactly(TAB);
    }


    @Test
    @DisplayName("판정한 요소 글과 예외 글에 넣은 값이 없다")
    void keepsValuesOutOfPlanText() {
        SimpleAuthPlan plan = plan();
        screens.request(OWNER, tab(), plan, "가짜톡", values());

        assertThat(plan.json()).doesNotContain(SECRET_BACK, NAME, PHONE);
        assertThat(plan.toString()).doesNotContain("가짜톡");
        assertThat(values().toString()).doesNotContain(SECRET_BACK);
    }
}
