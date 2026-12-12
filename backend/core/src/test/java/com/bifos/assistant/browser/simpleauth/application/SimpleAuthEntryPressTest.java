package com.bifos.assistant.browser.simpleauth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserAgentTabs;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.FakeCdp;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.login.application.SimpleAuthScreens;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthEntryOutcome;
import com.bifos.assistant.shared.util.Sha256;
import java.net.URI;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * 간편인증 도구가 여는 항목을 대신 누르는 길을 가짜 CDP 로 본다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」 의
 * 「여는 항목 누르기」, 설계 DECISION14). 확인한 신원, 이동과 새 창 끊기, 끊는 장치가 없을 때, 탭마다 한 번이다.
 */
@DisplayName("간편인증 여는 항목 누르기")
class SimpleAuthEntryPressTest {

    private static final Long OWNER = 7L;
    private static final URI CDP = URI.create("http://192.0.2.10:9999");
    private static final String PAGE = "https://www.example.com/login";
    private static final String TAB = "LOGIN1";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    /** 로그인 방식 고르기 화면에서 간편인증 항목(e2)의 신원이다. 목적지가 공개 웹이 아닌 링크라 사람만 할 요소로 읽힌다. */
    private static final List<Object> IDENTITY = List.of(Sha256.hex(PAGE + "\nD1"), List.of("e2", "link", "간편인증", true));

    private final FakeCdp cdp = new FakeCdp();
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final SimpleAuthScreens screens = mock(SimpleAuthScreens.class);
    private final BrowserOwnership owners = mock(BrowserOwnership.class);
    private List<Map<String, Object>> elements = methodPage();
    /** 누른 뒤 바뀔 화면이다. 없으면 그대로다. */
    private List<Map<String, Object>> afterClick;
    /** 누를 때 일어날 사건이다. */
    private Runnable onClick = () -> {
    };
    private SimpleAuthEntryPress press;
    /** 누르기 직전에 읽은 문서 시각이다. 확인 때(D1)와 다르면 그 사이 문서가 바뀐 것이다. */
    private String documentAtClick = "D1";


    private static List<Map<String, Object>> methodPage() {
        return List.of(Map.of("ref", "e1", "kind", "link", "label", "아이디 로그인", "href", "https://www.example.com/id", "free_click", true),
            Map.of("ref", "e2", "kind", "link", "label", "간편인증", "href", "javascript:simple()"));
    }


    private static List<Map<String, Object>> simpleAuthPage() {
        List<Map<String, Object>> page = new ArrayList<>(methodPage());
        page.add(Map.of("ref", "e3", "kind", "input", "label", "이름", "input_type", "text"));
        page.add(Map.of("ref", "e4", "kind", "input", "label", "휴대폰 번호", "input_type", "tel"));
        return page;
    }


    @BeforeEach
    void setUp() {
        UserBrowser browser = UserBrowser.create(OWNER, "p7", Instant.parse("2026-12-12T00:00:00Z"));
        ReflectionTestUtils.setField(browser, "id", 11L);
        when(tabs.running(OWNER)).thenReturn(Optional.of(new RunningBrowser(browser, CDP)));
        when(screens.entryTarget(any(), eq("e2"))).thenReturn(Optional.of(new SimpleAuthPlan.Target("sig-entry", "간편인증")));
        press = new SimpleAuthEntryPress(tabs, cdp, cdp, new BrowserUsage(), new BrowserAgentTabs(cdp, Clock.systemUTC()), screens, owners);
        press.timing(Duration.ofMillis(5), Duration.ofMillis(80));
        cdp.responses.put("Page.getFrameTree", "{\"frameTree\":{\"frame\":{\"id\":\"F1\"}}}");
        cdp.responses.put("Page.createIsolatedWorld", "{\"executionContextId\":7}");
        cdp.pages.add(new CdpTarget(TAB, "", PAGE));
        cdp.onSend = this::answer;
    }


    /** 읽기 식에는 지금 요소로, 누르기 식에는 눌렀다고 답하고 누를 때의 사건과 화면 바뀜을 일으킨다. */
    private void answer() {
        FakeCdp.Sent last = cdp.sent.getLast();
        if (last.method().equals("Target.setDiscoverTargets")) {
            // 실제 브라우저처럼 사건을 켜는 순간 이미 있는 창마다 생성 사건을 보낸다
            for (CdpTarget each : cdp.pages) {
                cdp.event(FakeCdp.BROWSER, "Target.targetCreated", "{\"targetInfo\":{\"targetId\":\"" + each.id() + "\",\"type\":\"page\",\"openerId\":\""
                    + (each.id().equals(TAB) ? "" : TAB) + "\"}}");
            }
            return;
        }
        if (!last.method().equals("Runtime.evaluate")) {
            return;
        }
        String expression = String.valueOf(last.params().get("expression"));
        if (expression.contains("performance.timeOrigin") && !expression.contains("__") && expression.length() < 100) {
            cdp.responses.put("Runtime.evaluate", JSON.writeValueAsString(Map.of("result", Map.of("value", List.of(PAGE, documentAtClick)))));
            return;
        }
        if (expression.contains("\"op\":\"click\"")) {
            cdp.responses.put("Runtime.evaluate", "{\"result\":{\"value\":{\"ok\":true}}}");
            if (afterClick != null) {
                elements = afterClick;
            }
            onClick.run();
            return;
        }
        Map<String, Object> value = new LinkedHashMap<>();
        value.put("url", PAGE);
        value.put("document", "D1");
        value.put("text", "");
        value.put("elements", elements);
        cdp.responses.put("Runtime.evaluate", JSON.writeValueAsString(Map.of("result", Map.of("value", value))));
    }


    private long clicks() {
        return cdp.sent("Runtime.evaluate").stream().filter(sent -> String.valueOf(sent.params().get("expression")).contains("\"op\":\"click\"")).count();
    }


    @Test
    @DisplayName("확인한 신원과 같은 간편인증 항목을 누르고 새 본인 정보 칸이 나오면 열렸다고 하며, 누르는 동안 문서 이동 멈춤과 새 창 사건을 켜고 누른 항목을 기억한다")
    void opensEntryWithGuard() {
        afterClick = simpleAuthPage();

        assertThat(press.open(OWNER, TAB, "e2", IDENTITY)).isEqualTo(SimpleAuthEntryOutcome.OPENED);

        assertThat(clicks()).isEqualTo(1);
        assertThat(cdp.methods()).contains("Fetch.enable", "Target.setDiscoverTargets");
        assertThat(press.pressedEntry(OWNER, TAB, "www.example.com")).hasValueSatisfying(entry -> assertThat(entry.signature()).isEqualTo("sig-entry"));
        assertThat(press.pressedEntry(OWNER, TAB, "other.example.com")).isEmpty();
    }


    @Test
    @DisplayName("이 탭이 전에 열어 둔 창(공지 팝업 같은 것)은 사건을 켤 때 생성 사건이 와도 닫지 않고, 칸이 나오면 열렸다고 한다")
    void keepsWindowsThatAlreadyExisted() {
        cdp.pages.add(new CdpTarget("OLD", "", "https://www.example.com/notice"));
        afterClick = simpleAuthPage();
        // 누른 뒤에도 같은 창의 생성 사건이 다시 와도 감시 전부터 있던 창이라 닫지 않는다
        onClick = () -> cdp.event(FakeCdp.BROWSER, "Target.targetCreated",
            "{\"targetInfo\":{\"targetId\":\"OLD\",\"type\":\"page\",\"openerId\":\"" + TAB + "\"}}");

        assertThat(press.open(OWNER, TAB, "e2", IDENTITY)).isEqualTo(SimpleAuthEntryOutcome.OPENED);

        assertThat(cdp.sent("Target.closeTarget")).isEmpty();
    }


    @Test
    @DisplayName("탭을 쥔 채 다시 읽은 요소가 이름과 신원은 같아도 결제로 분류되면 누르지 않는다")
    void rechecksClassificationOnReread() {
        elements = List.of(Map.of("ref", "e2", "kind", "link", "label", "간편인증", "href", "javascript:simple()", "human_only", true, "reason", "payment"));

        assertThat(press.open(OWNER, TAB, "e2", IDENTITY)).isEqualTo(SimpleAuthEntryOutcome.INVALID);

        assertThat(clicks()).isZero();
    }


    @Test
    @DisplayName("화면 식이 요소를 다시 찾지 못해 누르지 못했으면 그 탭의 누른 기록을 남기지 않아 다시 시도할 수 있다")
    void releasesRecordWhenClickFailed() {
        onClick = () -> cdp.responses.put("Runtime.evaluate", "{\"result\":{\"value\":{\"ok\":false}}}");

        assertThat(press.open(OWNER, TAB, "e2", IDENTITY)).isEqualTo(SimpleAuthEntryOutcome.INVALID);

        assertThat(press.pressedEntry(OWNER, TAB, "www.example.com")).isEmpty();
    }


    @Test
    @DisplayName("확인한 뒤 누르기 직전에 문서가 새로 고쳐졌으면(문서 시각이 다르면) 같은 번호와 이름의 요소라도 누르지 않는다")
    void refusesWhenDocumentReloadedBeforeClick() {
        documentAtClick = "D2";

        assertThat(press.open(OWNER, TAB, "e2", IDENTITY)).isEqualTo(SimpleAuthEntryOutcome.INVALID);

        assertThat(clicks()).isZero();
        assertThat(press.pressedEntry(OWNER, TAB, "www.example.com")).isEmpty();
    }


    @Test
    @DisplayName("누르기 식에 확인한 문서 시각과 같은 이름 수를 함께 보내 식이 누르기 직전에 다시 대조하게 한다")
    void sendsSeenDocumentToClick() {
        assertThat(press.open(OWNER, TAB, "e2", IDENTITY)).isEqualTo(SimpleAuthEntryOutcome.NO_FIELDS);

        assertThat(cdp.sent("Runtime.evaluate")).extracting(sent -> String.valueOf(sent.params().get("expression")))
            .anySatisfy(expression -> assertThat(expression).contains("\"op\":\"click\"", "\"seen\":", "\"document\":\"D1\"", "\"same\":1"));
    }


    @Test
    @DisplayName("사람이 「직접 할게요」 로 브라우저를 쥐고 있으면 누르지 않는다")
    void doesNotPressWhileHumanHolds() {
        when(owners.human(OWNER)).thenReturn(true);

        assertThat(press.open(OWNER, TAB, "e2", IDENTITY)).isEqualTo(SimpleAuthEntryOutcome.UNREADABLE);

        assertThat(clicks()).isZero();
    }


    @Test
    @DisplayName("지킬 탭이나 로그인 탭처럼 막힌 탭이면 누르지 않는다")
    void doesNotPressBlockedTab() {
        when(tabs.blocked(eq(OWNER), any(), any())).thenReturn(Set.of(TAB));

        assertThat(press.open(OWNER, TAB, "e2", IDENTITY)).isEqualTo(SimpleAuthEntryOutcome.UNREADABLE);

        assertThat(clicks()).isZero();
    }


    @Test
    @DisplayName("확인한 뒤 화면이 바뀌어 같은 번호의 요소가 다르면(옆 요소가 밀려 왔으면) 누르지 않는다")
    void refusesWhenIdentityChanged() {
        elements = List.of(Map.of("ref", "e2", "kind", "link", "label", "카카오 로그인", "href", "https://www.example.com/kakao", "free_click", true));

        assertThat(press.open(OWNER, TAB, "e2", IDENTITY)).isEqualTo(SimpleAuthEntryOutcome.INVALID);

        assertThat(clicks()).isZero();
    }


    @Test
    @DisplayName("누른 뒤 최상위 문서가 OAuth 승인 주소나 다른 사이트로 가려 하면 그 요청을 끊고 막았다고 한다. 같은 사이트 이동은 이어 간다")
    void stopsOAuthNavigation() {
        onClick = () -> {
            cdp.event(TAB, "Fetch.requestPaused", "{\"requestId\":\"R1\",\"frameId\":\"F1\",\"request\":{\"url\":\"https://www.example.com/next\"}}");
            cdp.event(TAB, "Fetch.requestPaused",
                "{\"requestId\":\"R2\",\"frameId\":\"F1\",\"request\":{\"url\":\"https://accounts.example.net/authorize?client_id=a&response_type=code\"}}");
        };

        assertThat(press.open(OWNER, TAB, "e2", IDENTITY)).isEqualTo(SimpleAuthEntryOutcome.LEFT);

        assertThat(cdp.sent("Fetch.continueRequest")).extracting(sent -> sent.params().get("requestId")).containsExactly("R1");
        assertThat(cdp.sent("Fetch.failRequest")).extracting(sent -> sent.params().get("requestId")).containsExactly("R2");
    }


    @Test
    @DisplayName("끼워진 화면의 승인 주소 요청도 끊는다")
    void stopsOAuthInFrame() {
        onClick = () -> cdp.event(TAB, "Fetch.requestPaused",
            "{\"requestId\":\"R3\",\"frameId\":\"F9\",\"request\":{\"url\":\"https://www.example.com/oauth/authorize?client_id=a&response_type=code\"}}");

        assertThat(press.open(OWNER, TAB, "e2", IDENTITY)).isEqualTo(SimpleAuthEntryOutcome.LEFT);

        assertThat(cdp.sent("Fetch.failRequest")).hasSize(1);
    }


    @Test
    @DisplayName("누른 뒤 그 탭이 새 창을 열면 닫고 막았다고 한다. 다른 탭이 연 창은 건드리지 않는다")
    void closesPopup() {
        onClick = () -> {
            cdp.event(FakeCdp.BROWSER, "Target.targetCreated", "{\"targetInfo\":{\"targetId\":\"OTHER\",\"type\":\"page\",\"openerId\":\"ELSE\"}}");
            cdp.event(FakeCdp.BROWSER, "Target.targetCreated", "{\"targetInfo\":{\"targetId\":\"POPUP\",\"type\":\"page\",\"openerId\":\"" + TAB + "\"}}");
        };

        assertThat(press.open(OWNER, TAB, "e2", IDENTITY)).isEqualTo(SimpleAuthEntryOutcome.LEFT);

        assertThat(cdp.sent("Target.closeTarget")).extracting(sent -> sent.params().get("targetId")).containsExactly("POPUP");
    }


    @Test
    @DisplayName("문서 이동 멈춤을 켜지 못하면 누르지 않는다")
    void doesNotPressWithoutGuard() {
        cdp.failMethod = "Fetch.enable";

        assertThat(press.open(OWNER, TAB, "e2", IDENTITY)).isEqualTo(SimpleAuthEntryOutcome.UNGUARDED);

        assertThat(clicks()).isZero();
    }


    @Test
    @DisplayName("같은 탭에서는 두 번 누르지 않고, 눌러도 새 칸이 나오지 않으면 칸이 없다고 한다")
    void pressesOncePerTab() {
        assertThat(press.open(OWNER, TAB, "e2", IDENTITY)).isEqualTo(SimpleAuthEntryOutcome.NO_FIELDS);
        assertThat(press.open(OWNER, TAB, "e2", IDENTITY)).isEqualTo(SimpleAuthEntryOutcome.ALREADY);

        assertThat(clicks()).isEqualTo(1);
    }


    @Test
    @DisplayName("누를 수 있는 공개 https 요소가 아니면(로그인 화면 요약이 서명을 주지 않으면) 누르지 않는다")
    void refusesWithoutEntryTarget() {
        when(screens.entryTarget(any(), eq("e2"))).thenReturn(Optional.empty());

        assertThat(press.open(OWNER, TAB, "e2", IDENTITY)).isEqualTo(SimpleAuthEntryOutcome.BLOCKED);

        assertThat(clicks()).isZero();
    }
}
