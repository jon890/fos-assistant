package com.bifos.assistant.browser.login.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserAgentTabs;
import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.FakeCdp;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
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
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;

/**
 * 카드가 보인 판단으로 값을 넣고 제출하는지 가짜 CDP 로 본다(docs/features/browser/in-chat-login/design.md 의 「PR8 값 넣기와 제출의 경계」, 스펙
 * REQ23). 판단이 고른 제출 단추가 마지막 칸과 같은 양식이면 그 단추를 누르고, 아니면 Enter 를 보낸다. 판단과 상관없이 코드가 보는 경계(비밀번호 칸이
 * 하나, 로그인 화면)를 넘지 않는다. 실제 Chromium 의 좌표는 {@code web/test/browser/login-screen-script.spec.ts} 가 본다.
 */
@DisplayName("판단으로 값 넣기")
class LoginFillTest {

    private static final Long OWNER = 7L;
    private static final URI CDP = URI.create("http://192.0.2.10:9999");
    private static final String LOGIN = "https://accounts.example.com/login";
    private static final String USER = "fos-test-user";
    private static final String SECRET = "fos-test-secret-Lf2";
    private static final double ORIGIN = 1001;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final FakeCdp cdp = new FakeCdp();
    private final LoginJudging judging = mock(LoginJudging.class);
    private final List<String> typed = new ArrayList<>();
    private List<LoginScreenDigest.Element> elements = List.of();
    /** 단추를 눌렀을 때 바뀔 화면이다. null 이면 그대로다. */
    private List<LoginScreenDigest.Element> afterClick;
    /** 가짜 화면의 주소다. */
    private String url = LOGIN;
    private LoginFill fill;


    private static LoginScreenDigest.Element input(int n, String type, String label) {
        return new LoginScreenDigest.Element(n, "input", type, "", label, "", "", "", 0, "", false);
    }


    private static LoginScreenDigest.Element button(int n, String type, String label, int form) {
        return new LoginScreenDigest.Element(n, "button", type, "", label, "", "", "", form, "", false);
    }


    @BeforeEach
    void setUp() {
        BrowserTabControl tabs = mock(BrowserTabControl.class);
        UserBrowser browser = UserBrowser.create(OWNER, "p7", Instant.parse("2026-12-05T00:00:00Z"));
        ReflectionTestUtils.setField(browser, "id", 11L);
        when(tabs.running(OWNER)).thenReturn(Optional.of(new RunningBrowser(browser, CDP)));
        BrowserSiteBlocks sites = mock(BrowserSiteBlocks.class);
        when(sites.loginForUser(anyLong())).thenReturn(url -> false);
        when(sites.forUser(anyLong())).thenReturn(url -> false);
        BrowserHumanHold humans = mock(BrowserHumanHold.class);
        BrowserLoginDriver driver = new BrowserLoginDriver(tabs, cdp, cdp, humans, new BrowserLoginHold(), sites, new BrowserUsage(),
            new BrowserAgentTabs(cdp, Clock.systemUTC()));
        driver.timing(Duration.ofMillis(5), Duration.ofMillis(20), Duration.ofMillis(40), Duration.ofMillis(300));
        fill = new LoginFill(driver, sites, humans, judging);
        cdp.responses.put("Page.getFrameTree", "{\"frameTree\":{\"frame\":{\"id\":\"F1\"}}}");
        cdp.responses.put("Page.createIsolatedWorld", "{\"executionContextId\":7}");
        cdp.pages.add(new CdpTarget("LOGIN1", "", LOGIN));
        cdp.onSend = this::answer;
    }


    /** 화면 요약, 요소 찾기, 초점, 판정 식에 지금 요소로 답한다. */
    private void answer() {
        FakeCdp.Sent last = cdp.sent.getLast();
        if (last.method().equals("Input.insertText")) {
            typed.add(String.valueOf(last.params().get("text")));
        }
        if (last.method().equals("Input.dispatchMouseEvent") && "mouseReleased".equals(last.params().get("type")) && afterClick != null) {
            elements = afterClick;
        }
        if (!last.method().equals("Runtime.evaluate")) {
            return;
        }
        String expression = String.valueOf(last.params().get("expression")).strip();
        String command = expression.substring(expression.lastIndexOf("})(") + 3, expression.length() - 1);
        Map<?, ?> parsed = "null".equals(command) ? Map.of() : JSON.readValue(command, HashMap.class);
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("top", true);
        state.put("timeOrigin", ORIGIN);
        state.put("url", url);
        state.put("ok", true);
        state.put("x", 10);
        state.put("y", 20);
        state.put("texts", List.of());
        List<Map<String, Object>> rows = new ArrayList<>();
        List<Map<String, Object>> fields = new ArrayList<>();
        for (LoginScreenDigest.Element element : elements) {
            rows.add(Map.of("n", element.n(), "tag", element.tag(), "type", element.type(), "label", element.label(), "form", element.form()));
            if (element.tag().equals("input")) {
                fields.add(Map.of("n", fields.size(), "kind", element.password() ? "password" : "username", "empty", true, "invalid", false));
            }
        }
        state.put("elements", rows);
        state.put("fields", fields);
        state.put("newPassword", false);
        if ("locate".equals(parsed.get("op"))) {
            state.put("ok", ((Number)parsed.get("n")).intValue() < elements.size());
        }
        cdp.responses.put("Runtime.evaluate", JSON.writeValueAsString(Map.of("result", Map.of("value", state))));
    }


    /** 지금 요소의 화면에 그 판단을 보인 진행 기록이다. */
    private LoginEntry shown(String answer) {
        LoginScreenDigest digest = new LoginScreenDigest(url, "", ORIGIN, List.of(), elements, List.of());
        LoginEntry entry = new LoginEntry(OWNER, Instant.now());
        entry.site = "example.com";
        entry.tab = new LoginTab("LOGIN1", "accounts.example.com", null);
        entry.shown = new JudgeSlot.Result(LoginJudgmentReader.read(answer, digest).orElse(null), digest, Instant.now());
        return entry;
    }


    private static LoginValues values() {
        return new LoginValues(Map.of("username", USER.getBytes(StandardCharsets.UTF_8), "password", SECRET.getBytes(StandardCharsets.UTF_8)));
    }


    private List<String> sentTypes(String method) {
        return cdp.sent(method).stream().map(sent -> String.valueOf(sent.params().get("type"))).toList();
    }


    @Test
    @DisplayName("제출 뒤 같은 문서의 칸 앞에 요소가 끼어 번호가 밀려도 실제로 넣은 칸을 비운다")
    void clearsShiftedFieldsAfterSubmit() {
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), button(2, "submit", "로그인", 0));
        LoginEntry entry = shown("{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"password\": 1, \"submit\": 2}");
        afterClick = List.of(button(0, "button", "닫기", -1), input(1, "text", "아이디"), input(2, "password", "비밀번호"), button(3, "submit", "로그인", 0));

        assertThat(fill.fill(entry, values()).orElseThrow().submitted()).isTrue();

        String clear = cdp.sent("Runtime.evaluate").stream().map(sent -> String.valueOf(sent.params().get("expression")))
            .filter(expression -> expression.contains("\"op\":\"clear\"")).reduce((first, second) -> second).orElseThrow();
        assertThat(clear).contains("\"ns\":[1,2]");
    }


    @Test
    @DisplayName("판단 뒤 같은 문서의 앞에 요소가 끼어 번호가 밀려도 서명이 하나만 맞는 요소로 옮겨 넣는다")
    void remapsShiftedElements() {
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), button(2, "submit", "로그인", 0));
        LoginEntry entry = shown("{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"password\": 1, \"submit\": 2}");
        elements = List.of(button(0, "button", "닫기", -1), input(1, "text", "아이디"), input(2, "password", "비밀번호"), button(3, "submit", "로그인", 0));

        Optional<Judged> judged = fill.fill(entry, values());

        assertThat(judged).isPresent();
        assertThat(judged.get().submitted()).isTrue();
        assertThat(typed).containsExactly(USER, SECRET);
        assertThat(cdp.sent("Runtime.evaluate")).anyMatch(sent -> String.valueOf(sent.params().get("expression")).contains("\"op\":\"locate\"")
            && String.valueOf(sent.params().get("expression")).contains("\"n\":3"));
    }


    @Test
    @DisplayName("판단이 고른 제출 단추가 칸과 같은 양식이면 보기 단추가 앞에 있어도 그 단추를 누르고 Enter 를 보내지 않는다")
    void pressesJudgedSubmitButton() {
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), button(2, "button", "보기", 0), button(3, "submit", "로그인", 0));
        LoginEntry entry = shown("{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"password\": 1, \"submit\": 3}");

        Optional<Judged> judged = fill.fill(entry, values());

        assertThat(judged).isPresent();
        assertThat(judged.get().submitted()).isTrue();
        assertThat(typed).containsExactly(USER, SECRET);
        assertThat(cdp.sent("Runtime.evaluate")).anyMatch(sent -> String.valueOf(sent.params().get("expression")).contains("\"op\":\"locate\"")
            && String.valueOf(sent.params().get("expression")).contains("\"n\":3"));
        assertThat(sentTypes("Input.dispatchMouseEvent")).containsExactly("mousePressed", "mouseReleased");
        assertThat(cdp.sent("Input.dispatchKeyEvent")).isEmpty();
    }


    @Test
    @DisplayName("판단이 제출 단추를 고르지 않았거나 다른 양식의 단추면 마지막 칸에서 Enter 를 보낸다")
    void sendsEnterWithoutSameFormButton() {
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), button(2, "submit", "로그인", 5));
        LoginEntry entry = shown("{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"password\": 1, \"submit\": 2}");

        assertThat(fill.fill(entry, values()).orElseThrow().submitted()).isTrue();

        assertThat(cdp.sent("Input.dispatchMouseEvent")).isEmpty();
        assertThat(sentTypes("Input.dispatchKeyEvent")).containsExactly("keyDown", "keyUp");
    }


    @Test
    @DisplayName("판단이 칸을 골라도 비밀번호 칸이 둘인 화면에는 넣지 않고 제출하지 않는다")
    void refusesTwoPasswordFields() {
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), input(2, "password", "비밀번호 확인"), button(3, "submit", "로그인", 0));
        LoginEntry entry = shown("{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"password\": 1, \"submit\": 3}");

        Judged judged = fill.fill(entry, values()).orElseThrow();

        assertThat(judged.submitted()).isFalse();
        assertThat(typed).isEmpty();
        assertThat(cdp.sent("Input.dispatchMouseEvent")).isEmpty();
        assertThat(cdp.sent("Input.dispatchKeyEvent")).isEmpty();
    }


    @Test
    @DisplayName("판단이 로그인 화면이 아니라고 본 카드에 꾸민 넣기 요청이 와도 넣지 않는다")
    void notLoginScreenIsNotFilled() {
        elements = List.of(input(0, "text", "검색"), input(1, "password", "비밀번호"));
        LoginEntry entry = shown("{\"login\": false}");

        Judged judged = fill.fill(entry, values()).orElseThrow();

        assertThat(judged.submitted()).isFalse();
        assertThat(typed).isEmpty();
        assertThat(cdp.sent("Input.dispatchKeyEvent")).isEmpty();
    }


    @Test
    @DisplayName("카드가 보인 판단이 없으면 비워 두고 부르는 쪽이 판정 식으로 넣게 한다")
    void withoutJudgmentFallsBack() {
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"));
        LoginEntry entry = shown("{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"password\": 1}");
        entry.shown = null;

        assertThat(fill.fill(entry, values())).isEmpty();
        assertThat(cdp.sent).isEmpty();
    }


    @Test
    @DisplayName("저장값을 넣은 흐름도 넣은 아이디를 가리기용으로 쥔 채 판단이 고른 칸에 넣는다")
    void savedFlowFillsJudgedFields() {
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"));
        LoginEntry entry = shown("{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"password\": 1}");
        entry.savedUsername = "fos-test-saved".getBytes(StandardCharsets.UTF_8);

        assertThat(fill.fill(entry, values())).isPresent();
        assertThat(cdp.sent).isNotEmpty();
    }


    @Test
    @DisplayName("판단이 실패해 칸 없는 카드를 보였으면 넣기 요청이 와도 판정 식으로 넣지 않는다")
    void failedJudgmentIsNotFilled() {
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"));
        LoginEntry entry = shown("{}");

        Judged judged = fill.fill(entry, values()).orElseThrow();

        assertThat(judged.submitted()).isFalse();
        assertThat(cdp.sent).isEmpty();
    }


    /** 그 흐름에서 우리가 값을 제출한 뒤의 진행 기록이다. */
    private LoginEntry submitted(String answer) {
        LoginEntry entry = shown(answer);
        entry.progress = new LoginForm.Progress("accounts.example.com",
            Optional.of(LoginStep.CREDENTIALS), ORIGIN - 1, Set.of("username", "password"), false);
        return entry;
    }


    private static LoginValues one(String field, String value) {
        return new LoginValues(Map.of(field, value.getBytes(StandardCharsets.UTF_8)));
    }


    @Test
    @DisplayName("제출 뒤 보안 질문 화면에는 답 칸에 답을 넣고 제출하며, 2단계 인증 제출로 남긴다")
    void fillsQuestionAnswer() {
        elements = List.of(input(0, "text", "답"), button(1, "submit", "확인", 0));
        LoginEntry entry = submitted("{\"login\": true, \"stage\": \"question\", \"answer\": 0, \"submit\": 1}");

        Judged judged = fill.fill(entry, one("answer", "fos-test-answer")).orElseThrow();

        assertThat(judged.submitted()).isTrue();
        assertThat(typed).containsExactly("fos-test-answer");
    }


    @Test
    @DisplayName("답과 그림 글자만 넣는 칸은 제출하기 전이거나 비밀번호 칸이 보이는 화면이면 넣지 않는다")
    void oneTimeValuesKeepCodeBoundary() {
        elements = List.of(input(0, "text", "답"), button(1, "submit", "확인", 0));
        assertThat(fill.fill(shown("{\"login\": true, \"stage\": \"question\", \"answer\": 0}"), one("answer", "x")).orElseThrow().submitted())
            .isFalse();

        elements = List.of(input(0, "text", "글자"), input(1, "password", "비밀번호"), new LoginScreenDigest.Element(100_000, "img", "", "", "c.png"));
        LoginEntry entry = submitted("{\"login\": true, \"stage\": \"captcha\", \"captcha\": {\"image\": 100000, \"field\": 0}}");
        assertThat(fill.fill(entry, one("captcha", "x")).orElseThrow().submitted()).isFalse();
        assertThat(typed).isEmpty();
    }


    @Test
    @DisplayName("로그인 칸과 함께인 그림 글자는 아이디, 비밀번호 다음에 같은 제출로 넣고, 카드가 그림 글자를 보내지 않았으면 칸만 넣는다")
    void fillsCaptchaWithCredentials() {
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), input(2, "text", "글자"), button(3, "submit", "로그인", 0),
            new LoginScreenDigest.Element(100_000, "img", "", "", "c.png"));
        String answer = "{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"password\": 1, \"submit\": 3, "
            + "\"captcha\": {\"image\": 100000, \"field\": 2}}";

        Map<String, byte[]> sent = new LinkedHashMap<>();
        sent.put("username", USER.getBytes(StandardCharsets.UTF_8));
        sent.put("password", SECRET.getBytes(StandardCharsets.UTF_8));
        sent.put("captcha", "AB12".getBytes(StandardCharsets.UTF_8));
        assertThat(fill.fill(shown(answer), new LoginValues(sent)).orElseThrow().submitted()).isTrue();
        assertThat(typed).containsExactly(USER, SECRET, "AB12");

        typed.clear();
        assertThat(fill.fill(shown(answer), values()).orElseThrow().submitted()).isTrue();
        assertThat(typed).containsExactly(USER, SECRET);
    }


    @Test
    @DisplayName("로그인 탭의 처음 호스트가 아니어도 같은 등록 도메인 아래 로그인 화면이면 넣고, 그 호스트에 남은 승인 기다림 화면을 끝으로 보지 않는다")
    void fillsSameSiteOtherHostAndKeepsItAsLoginHost() {
        url = "https://login.example.com/signin";
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), button(2, "submit", "로그인", 0));
        LoginEntry entry = shown("{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"password\": 1, \"submit\": 2}");
        entry.tab = new LoginTab("LOGIN1", "www.example.com", null);
        afterClick = List.of();

        Judged judged = fill.fill(entry, values()).orElseThrow();

        assertThat(typed).containsExactly(USER, SECRET);
        assertThat(judged.submitted()).isTrue();
        assertThat(judged.step()).isNotEqualTo(LoginStep.DONE);
        assertThat(judged.progress().loginHost()).isEqualTo("login.example.com");
    }


    @Test
    @DisplayName("판단이 칸을 골라도 그 줄의 등록 도메인 밖이거나 https 가 아닌 화면에는 넣지 않는다")
    void refusesOutsideRegisteredDomain() {
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), button(2, "submit", "로그인", 0));
        for (String other : List.of("https://login.example.net/signin", "http://login.example.com/signin")) {
            url = other;
            LoginEntry entry = shown("{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"password\": 1, \"submit\": 2}");

            assertThat(fill.fill(entry, values()).orElseThrow().submitted()).as(other).isFalse();
        }
        assertThat(typed).isEmpty();
    }
}
