package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserWorkPages;
import com.bifos.assistant.browser.login.domain.LoginJudgmentReader;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bifos.assistant.browser.application.BrowserAgentTabs;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.FakeCdp;
import com.bifos.assistant.browser.application.FakeLoginLink;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.slf4j.LoggerFactory;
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
    private final Logger logger = (Logger)LoggerFactory.getLogger(LoginFill.class);
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private List<LoginScreenDigest.Element> elements = List.of();
    /** 단추를 눌렀을 때 바뀔 화면이다. null 이면 그대로다. */
    private List<LoginScreenDigest.Element> afterClick;
    /** 가짜 화면의 주소다. */
    private String url = LOGIN;
    private LoginFill fill;
    /** 끼워진 화면들이다. 비었으면 최상위 문서뿐이다. 첫 화면의 부모는 최상위(F1)다. */
    private List<Inner> inners = List.of();
    /** 끼워진 화면 문서가 초점을 쥐었는가. */
    private boolean innerFocused = true;
    private static final double INNER_ORIGIN = 2002;
    /** 가짜 유지 선택이 켜져 있는가. 유지 읽기 명령 뒤 누르면 켜진다. */
    private boolean keepOn;
    /** 가짜 유지 선택의 동의 낱말 확인 재료다. */
    private String keepText = "로그인 상태 유지";
    /** 유지 읽기 명령을 받은 횟수다. */
    private int keepReads;
    /** 이 차례(0부터)의 유지 읽기는 식 예외로 답한다. */
    private int failKeepRead = -1;
    /** 이 차례(0부터)의 유지 읽기는 꺼짐으로 답한다. 제출 직전에 사람이나 사이트가 끈 경우다. */
    private int offKeepRead = -1;
    /** 가짜 최상위 문서의 시작 시각이다. 바꾸면 문서가 바뀐 것이다. */
    private double origin = ORIGIN;
    /** 글자를 넣을 때마다 차례로 바뀔 화면들이다. */
    private final ArrayDeque<List<LoginScreenDigest.Element>> afterTypes = new ArrayDeque<>();
    /** 초점 명령 횟수와, 실패로 답할 차례(1부터)다. 0 이면 실패하지 않는다. */
    private int focusCalls;
    private int failFocusAt;
    /** 실패한 초점 뒤에 바뀔 화면이다. null 이면 그대로다. */
    private List<LoginScreenDigest.Element> afterFocusFail;
    /** 첫 글자를 넣은 뒤 바뀔 화면이다. null 이면 그대로다. */
    private List<LoginScreenDigest.Element> afterType;
    /** 초점 명령이 그 번호의 요소 태그를 보는가. */
    private boolean checkFocusTag;
    /** 초점 명령이 실패로 답하는 남은 횟수다. */
    private int focusMisses = Integer.MAX_VALUE;
    /** 초점 명령이 실패로 답할 때의 까닭 종류다. null 이면 초점을 준다. */
    private String focusMiss;
    /** 마지막으로 받은 화면 명령이다. */
    private String lastOp = "";


    /** 가짜 끼워진 화면이다. {@code parent} 는 부모 frame 번호다. */
    private record Inner(String id, String parent, String url, boolean shown, List<LoginScreenDigest.Element> elements) {
    }


    private static LoginScreenDigest.Element input(int n, String type, String label) {
        return new LoginScreenDigest.Element(n, "input", type, "", label, "", "", "", 0, "", false);
    }


    private static LoginScreenDigest.Element checkbox(int n, String label) {
        return new LoginScreenDigest.Element(n, "input", "checkbox", "", label, "", "", "", 0, "", false);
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
        BrowserLoginDriver driver = new BrowserLoginDriver(tabs, cdp, cdp, new BrowserLoginHold(), new BrowserUsage(),
            new BrowserAgentTabs(cdp, Clock.systemUTC()), new BrowserWorkPages(), mock(LoginReads.class), new FakeLoginLink());
        driver.timing(Duration.ofMillis(5), Duration.ofMillis(20), Duration.ofMillis(40), Duration.ofMillis(300));
        fill = new LoginFill(driver, judging);
        cdp.responses.put("Page.getFrameTree", "{\"frameTree\":{\"frame\":{\"id\":\"F1\"}}}");
        cdp.responses.put("Page.createIsolatedWorld", "{\"executionContextId\":7}");
        cdp.pages.add(new CdpTarget("LOGIN1", "", LOGIN));
        cdp.onSend = this::answer;
        logs.start();
        logger.addAppender(logs);
    }


    @AfterEach
    void tearDown() {
        logger.detachAppender(logs);
    }


    /** 값을 넣지 않고 돌아간 까닭 로그 줄이다. */
    private List<String> skipped() {
        return logs.list.stream().map(ILoggingEvent::getFormattedMessage).filter(line -> line.startsWith("login fill skipped")).toList();
    }


    private Map<String, Object> tree(String id, String frameUrl) {
        List<Map<String, Object>> children = inners.stream().filter(inner -> inner.parent().equals(id)).map(inner -> tree(inner.id(), inner.url()))
            .toList();
        return Map.of("frame", Map.of("id", id, "url", frameUrl), "childFrames", children);
    }


    /** 끼워진 화면의 프레임 트리, 실행 공간, 틀 요소에 답한다. 실행 공간 번호는 최상위가 7, 끼워진 화면이 그 차례 + 20 이다. */
    private boolean answerFrames(FakeCdp.Sent last) {
        Map<String, Object> params = last.params();
        Object reply = switch (last.method()) {
            case "Page.getFrameTree" -> Map.of("frameTree", tree("F1", url));
            case "Page.createIsolatedWorld" -> Map.of("executionContextId", "F1".equals(params.get("frameId")) ? 7
                : 20 + inners.indexOf(inners.stream().filter(inner -> inner.id().equals(params.get("frameId"))).findFirst().orElseThrow()));
            case "DOM.getFrameOwner" -> Map.of("backendNodeId", 100 + inners.indexOf(inners.stream()
                .filter(inner -> inner.id().equals(params.get("frameId"))).findFirst().orElseThrow()));
            case "DOM.resolveNode" -> Map.of("object", Map.of("objectId", String.valueOf(params.get("backendNodeId"))));
            case "DOM.getBoxModel" -> Map.of("model", Map.of("content", List.of(100, 200, 300, 200, 300, 400, 100, 400)));
            case "Runtime.callFunctionOn" -> Map.of("result", Map.of("value", String.valueOf(params.get("functionDeclaration")).contains("elementFromPoint")
                || inners.get(Integer.parseInt(String.valueOf(params.get("objectId"))) - 100).shown()));
            default -> null;
        };
        if (reply != null) {
            cdp.responses.put(last.method(), JSON.writeValueAsString(reply));
        }
        return reply != null;
    }


    /** 화면 요약, 요소 찾기, 초점, 판정 식에 지금 요소로 답한다. */
    private void answer() {
        FakeCdp.Sent last = cdp.sent.getLast();
        if (!inners.isEmpty() && answerFrames(last)) {
            return;
        }
        if (last.method().equals("Input.insertText")) {
            typed.add(String.valueOf(last.params().get("text")));
            if (afterType != null) {
                elements = afterType;
                afterType = null;
            } else if (!afterTypes.isEmpty()) {
                elements = afterTypes.removeFirst();
            }
        }
        if (last.method().equals("Input.dispatchMouseEvent") && "mouseReleased".equals(last.params().get("type")) && "keep".equals(lastOp)) {
            keepOn = true;
            return;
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
        lastOp = String.valueOf(parsed.get("op"));
        int context = ((Number)last.params().getOrDefault("contextId", 7)).intValue();
        Inner inner = context >= 20 ? inners.get(context - 20) : null;
        List<LoginScreenDigest.Element> elements = inner == null ? this.elements : inner.elements();
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("top", inner == null);
        state.put("timeOrigin", inner == null ? origin : INNER_ORIGIN);
        state.put("url", inner == null ? url : inner.url());
        state.put("focused", inner == null || innerFocused);
        state.put("ok", true);
        state.put("x", 10);
        state.put("y", 20);
        state.put("texts", List.of());
        List<Map<String, Object>> rows = new ArrayList<>();
        List<Map<String, Object>> fields = new ArrayList<>();
        for (LoginScreenDigest.Element element : elements) {
            rows.add(Map.of("n", element.n(), "tag", element.tag(), "type", element.type(), "label", element.label(), "form", element.form()));
            if (element.tag().equals("input") && !element.checkbox()) {
                fields.add(Map.of("n", fields.size(), "kind", element.password() ? "password" : "username", "empty", true, "invalid", false));
            }
        }
        state.put("elements", rows);
        state.put("fields", fields);
        state.put("newPassword", false);
        if ("focus".equals(parsed.get("op")) && checkFocusTag) {
            // 실제 화면 식처럼 그 번호의 요소 태그가 다르면 초점을 주지 않는다
            int n = ((Number)parsed.get("n")).intValue();
            boolean same = n < elements.size() && elements.get(n).tag().equals(parsed.get("tag"));
            state.put("ok", same);
            if (!same) {
                state.put("why", "tag");
            }
        }
        if ("focus".equals(parsed.get("op")) && ++focusCalls == failFocusAt) {
            state.put("ok", false);
            state.put("why", "active_div");
            if (afterFocusFail != null) {
                // 초점이 실패한 뒤 비우기 전에 사이트가 요소를 또 끼웠다
                this.elements = afterFocusFail;
            }
        }
        if ("focus".equals(parsed.get("op")) && focusMiss != null && focusMisses-- > 0) {
            state.put("ok", false);
            state.put("why", focusMiss);
        }
        if ("locate".equals(parsed.get("op"))) {
            state.put("ok", ((Number)parsed.get("n")).intValue() < elements.size());
        }
        if ("keep".equals(parsed.get("op"))) {
            int read = keepReads++;
            if (read == failKeepRead) {
                cdp.responses.put("Runtime.evaluate", "{\"exceptionDetails\":{\"text\":\"fail\"}}");
                return;
            }
            state.put("checked", keepOn && read != offKeepRead);
            state.put("consent", keepText);
        }
        cdp.responses.put("Runtime.evaluate", JSON.writeValueAsString(Map.of("result", Map.of("value", state))));
    }


    /** 지금 요소의 화면에 그 판단을 보인 진행 기록이다. 끼워진 화면이 있으면 그 화면 요소를 화면 번호와 함께 더한다. */
    private LoginEntry shown(String answer) {
        List<LoginScreenDigest.Element> all = new ArrayList<>(elements);
        List<LoginScreenDigest.Inner> innerDocs = new ArrayList<>();
        for (int i = 0; i < inners.size(); i++) {
            int index = i + 1;
            innerDocs.add(new LoginScreenDigest.Inner(index, inners.get(i).id(), inners.get(i).url(), INNER_ORIGIN));
            inners.get(i).elements().forEach(element -> all.add(element.in(index)));
        }
        LoginScreenDigest digest = new LoginScreenDigest(url, "", ORIGIN, List.of(), all, List.of(), innerDocs);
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


    /** 아이디 0, 비밀번호 1, 유지 체크 2, 로그인 단추 3 의 화면에 그 판단을 보인 진행 기록이다. 제출 단추가 없으면 판단에서 뺀다. */
    private LoginEntry keepScreen(boolean submitButton) {
        elements = submitButton ? List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), checkbox(2, "로그인 상태 유지"), button(3, "submit", "로그인", 0))
            : List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), checkbox(2, "로그인 상태 유지"));
        return shown("{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"password\": 1, \"keep\": 2"
            + (submitButton ? ", \"submit\": 3}" : "}"));
    }


    /** 제출(Enter 나 로그인 단추) 전에 넣은 칸을 비우는 명령을 보냈는가. 제출 뒤 같은 문서에 남은 칸을 비우는 것은 지금 동작이라 세지 않는다. */
    private boolean clearedBeforeSubmit() {
        List<FakeCdp.Sent> sent = cdp.sent;
        int submit = -1;
        for (int i = 0; i < sent.size(); i++) {
            String method = sent.get(i).method();
            if (method.equals("Input.dispatchKeyEvent") || method.equals("Input.dispatchMouseEvent") && "mouseReleased".equals(sent.get(i).params().get("type"))) {
                submit = i;
            }
        }
        for (int i = 0; i < submit; i++) {
            if (String.valueOf(sent.get(i).params().get("expression")).contains("\"op\":\"clear\"")) {
                return true;
            }
        }
        return false;
    }


    @Test
    @DisplayName("꺼진 로그인 상태 유지 체크는 값을 넣기 전에 눌러 켜고, 제출 직전에도 켜져 있으면 켠 사이트에 그 등록 도메인을 더한다")
    void pressesKeepBeforeFilling() {
        LoginEntry entry = keepScreen(true);

        assertThat(fill.fill(entry, values()).orElseThrow().submitted()).isTrue();

        assertThat(keepOn).isTrue();
        assertThat(typed).containsExactly(USER, SECRET);
        assertThat(sentTypes("Input.dispatchMouseEvent")).as("유지 누르기 뒤 로그인 단추").containsExactly("mousePressed", "mouseReleased", "mousePressed",
            "mouseReleased");
        assertThat(cdp.methods().indexOf("Input.insertText")).isGreaterThan(cdp.methods().indexOf("Input.dispatchMouseEvent"));
        assertThat(cdp.sent("Page.enable")).as("유지 누르기는 창 받기 연결을 따로 붙인다").isNotEmpty();
        assertThat(entry.keptSites).containsExactly("example.com");
        assertThat(entry.keeping).isFalse();
    }


    @Test
    @DisplayName("이미 켜진 유지 체크는 누르지 않고, 서버가 켠 것이 아니라 켠 사이트에도 더하지 않는다")
    void alreadyOnIsNotPressed() {
        LoginEntry entry = keepScreen(true);
        keepOn = true;

        assertThat(fill.fill(entry, values()).orElseThrow().submitted()).isTrue();

        assertThat(sentTypes("Input.dispatchMouseEvent")).as("로그인 단추만").containsExactly("mousePressed", "mouseReleased");
        assertThat(entry.keptSites).isEmpty();
    }


    @Test
    @DisplayName("유지 체크의 글에 동의 낱말이 있으면 누르지 않고 값만 넣어 제출한다")
    void consentMixedKeepIsNotPressed() {
        LoginEntry entry = keepScreen(true);
        keepText = "자동 로그인(마케팅 정보 수신 동의)";

        assertThat(fill.fill(entry, values()).orElseThrow().submitted()).isTrue();

        assertThat(keepOn).isFalse();
        assertThat(sentTypes("Input.dispatchMouseEvent")).containsExactly("mousePressed", "mouseReleased");
        assertThat(entry.keptSites).isEmpty();
    }


    @Test
    @DisplayName("유지 누르기가 예외로 끝나도 값을 넣고 Enter 로 제출하며, 넣은 칸을 비우지 않고 켠 사이트에 더하지 않는다")
    void keepPressFailureStillSubmits() {
        LoginEntry entry = keepScreen(false);
        cdp.failMethod = "Input.dispatchMouseEvent";

        assertThat(fill.fill(entry, values()).orElseThrow().submitted()).isTrue();

        assertThat(typed).containsExactly(USER, SECRET);
        assertThat(sentTypes("Input.dispatchKeyEvent")).containsExactly("keyDown", "keyUp");
        assertThat(clearedBeforeSubmit()).isFalse();
        assertThat(entry.keptSites).isEmpty();
        assertThat(entry.keeping).isFalse();
    }


    @Test
    @DisplayName("제출 직전의 켜짐 다시 읽기가 예외로 끝나거나 꺼짐이면 켠 사이트에 더하지 않고 그대로 제출한다")
    void rereadFailureOrOffIsNotKept() {
        LoginEntry failed = keepScreen(true);
        failKeepRead = 2;

        assertThat(fill.fill(failed, values()).orElseThrow().submitted()).isTrue();
        assertThat(failed.keptSites).isEmpty();
        assertThat(clearedBeforeSubmit()).isFalse();

        keepOn = false;
        keepReads = 0;
        failKeepRead = -1;
        offKeepRead = 2;
        LoginEntry off = keepScreen(true);
        assertThat(fill.fill(off, values()).orElseThrow().submitted()).isTrue();
        assertThat(off.keptSites).isEmpty();
    }


    @Test
    @DisplayName("제출 단추가 없는 화면에서 유지를 켠 뒤에도 마지막 칸에 초점을 두고 Enter 로 제출한다")
    void enterAfterKeep() {
        LoginEntry entry = keepScreen(false);

        assertThat(fill.fill(entry, values()).orElseThrow().submitted()).isTrue();

        assertThat(sentTypes("Input.dispatchMouseEvent")).containsExactly("mousePressed", "mouseReleased");
        assertThat(sentTypes("Input.dispatchKeyEvent")).containsExactly("keyDown", "keyUp");
        List<String> methods = cdp.methods();
        assertThat(methods.lastIndexOf("Input.insertText")).isGreaterThan(methods.lastIndexOf("Input.dispatchMouseEvent"));
        assertThat(entry.keptSites).containsExactly("example.com");
    }


    @Test
    @DisplayName("같은 문서에서 두 번째 넣기는 유지 선택을 다시 누르지 않는다")
    void keepIsTriedOncePerDocument() {
        LoginEntry entry = keepScreen(true);
        assertThat(fill.fill(entry, values()).orElseThrow().submitted()).isTrue();
        keepOn = false;
        cdp.sent.clear();

        assertThat(fill.fill(entry, values()).orElseThrow().submitted()).isTrue();

        assertThat(sentTypes("Input.dispatchMouseEvent")).as("로그인 단추만").containsExactly("mousePressed", "mouseReleased");
    }


    @Test
    @DisplayName("인증번호 단계의 기기 기억 체크도 값을 넣기 전에 켠다")
    void codeStageRemembersDevice() {
        elements = List.of(input(0, "text", "인증번호"), checkbox(1, "이 기기 기억하기"), button(2, "submit", "확인", 0));
        LoginEntry entry = submitted("{\"login\": true, \"stage\": \"code\", \"code\": 0, \"keep\": 1, \"submit\": 2}");

        assertThat(fill.fill(entry, one("code", "123456")).orElseThrow().submitted()).isTrue();

        assertThat(keepOn).isTrue();
        assertThat(entry.keptSites).containsExactly("example.com");
    }


    @Test
    @DisplayName("판단의 유지 체크가 등록 도메인이 다른 끼워진 화면에 있으면 누르지 않는다")
    void otherSiteFrameKeepIsNotPressed() {
        inners = List.of(new Inner("F2", "F1", "https://widget.example.net/frame", true, List.of(checkbox(0, "로그인 상태 유지"))));
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), button(2, "submit", "로그인", 0));
        LoginEntry entry = shown("{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"password\": 1, \"submit\": 2, \"keep\": "
            + LoginScreenDigest.FRAME_STEP + "}");

        assertThat(fill.fill(entry, values()).orElseThrow().submitted()).isTrue();

        assertThat(keepReads).isZero();
        assertThat(entry.keptSites).isEmpty();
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


    private static final String FRAME_ANSWER = "{\"login\": true, \"stage\": \"credentials\", \"username\": 1000000, \"password\": 1000001, "
        + "\"submit\": 1000002}";


    private static List<LoginScreenDigest.Element> frameForm() {
        return List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), button(2, "submit", "계속", 0));
    }


    @Test
    @DisplayName("최상위와 같은 등록 도메인의 끼워진 화면 칸에는 그 화면의 실행 공간에서 초점을 주고 넣으며, 제출 단추는 틀 위치를 더한 좌표로 누른다")
    void fillsSameSiteFrame() {
        inners = List.of(new Inner("F2", "F1", "https://idmsa.example.com/signin", true, frameForm()));
        LoginEntry entry = shown(FRAME_ANSWER);

        Judged judged = fill.fill(entry, values()).orElseThrow();

        assertThat(judged.submitted()).isTrue();
        assertThat(typed).containsExactly(USER, SECRET);
        assertThat(cdp.sent("Runtime.evaluate")).filteredOn(sent -> String.valueOf(sent.params().get("expression")).contains("\"op\":\"focus\""))
            .allMatch(sent -> ((Number)sent.params().get("contextId")).intValue() == 20)
            .anyMatch(sent -> LoginScriptCommand.of(sent.params().get("expression")).path("n").asInt(-1) == 1);
        assertThat(cdp.sent("Input.dispatchMouseEvent")).allMatch(sent -> ((Number)sent.params().get("x")).doubleValue() == 110
            && ((Number)sent.params().get("y")).doubleValue() == 220);
        // 다시 뜬 Control Plane 이 남은 로그인 탭을 찾도록 첫 글자를 넣기 전에 최상위 문서에 넣은 표시를 남긴다
        List<String> order = cdp.sent.stream().filter(sent -> sent.method().equals("Input.insertText") || (sent.method().equals("Runtime.evaluate")
            && String.valueOf(sent.params().get("expression")).contains("\"op\":\"mark\"") && ((Number)sent.params().get("contextId")).intValue() == 7))
            .map(FakeCdp.Sent::method).toList();
        assertThat(order).startsWith("Runtime.evaluate", "Input.insertText");
    }


    @Test
    @DisplayName("끼워진 화면 문서가 초점을 쥐지 못하면 글자를 보내지 않는다")
    void refusesFrameWithoutFocus() {
        inners = List.of(new Inner("F2", "F1", "https://idmsa.example.com/signin", true, frameForm()));
        innerFocused = false;

        assertThat(fill.fill(shown(FRAME_ANSWER), values()).orElseThrow().submitted()).isFalse();
        assertThat(typed).isEmpty();
    }


    @Test
    @DisplayName("등록 도메인이 다른 끼워진 화면, 부모 하나가 다른 등록 도메인인 중첩 화면, 보이지 않는 화면, http 화면의 칸에는 넣지 않는다")
    void refusesFramesOutsideBoundary() {
        Map<String, List<Inner>> cases = new LinkedHashMap<>();
        cases.put("다른 등록 도메인", List.of(new Inner("F2", "F1", "https://login.example.net/frame", true, frameForm())));
        cases.put("부모가 다른 등록 도메인", List.of(new Inner("F2", "F1", "https://ads.example.net/slot", true, List.of()),
            new Inner("F3", "F2", "https://login.example.com/frame", true, frameForm())));
        cases.put("보이지 않는 화면", List.of(new Inner("F2", "F1", "https://login.example.com/frame", false, frameForm())));
        cases.put("http 화면", List.of(new Inner("F2", "F1", "http://login.example.com/frame", true, frameForm())));
        for (Map.Entry<String, List<Inner>> each : cases.entrySet()) {
            inners = each.getValue();
            // 판단이 끼워진 화면 칸을 골랐다고 꾸민다. 넣을 때 다시 읽은 요약에 그 화면이 없어 칸을 찾지 못한다
            inners = List.of(new Inner(each.getValue().getLast().id(), "F1", each.getValue().getLast().url(), true, frameForm()));
            LoginEntry entry = shown(FRAME_ANSWER);
            inners = each.getValue();

            assertThat(fill.fill(entry, values()).orElseThrow().submitted()).as(each.getKey()).isFalse();
        }
        assertThat(typed).isEmpty();
        assertThat(cdp.sent("Page.createIsolatedWorld")).allMatch(sent -> "F1".equals(sent.params().get("frameId")));
    }


    @Test
    @DisplayName("칸이 든 끼워진 화면의 호스트가 내부 주소면 넣지 않는다")
    void refusesInternalFrameHost() {
        inners = List.of(new Inner("F2", "F1", "https://account.internal/frame", true, frameForm()));

        assertThat(fill.fill(shown(FRAME_ANSWER), values()).orElseThrow().submitted()).isFalse();
        assertThat(typed).isEmpty();
    }


    @Test
    @DisplayName("아이디는 최상위, 비밀번호는 끼워진 화면처럼 고른 칸이 두 문서에 나뉘면 넣지 않고, 두 문서의 비밀번호 칸을 함께 세어 둘이면 넣지 않는다")
    void refusesSplitDocumentsAndCountsPasswordsAcross() {
        elements = List.of(input(0, "text", "아이디"));
        inners = List.of(new Inner("F2", "F1", "https://idmsa.example.com/signin", true, List.of(input(0, "password", "비밀번호"))));
        assertThat(fill.fill(shown("{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"password\": 1000000}"), values())
            .orElseThrow().submitted()).isFalse();

        elements = List.of(input(0, "password", "비밀번호"));
        inners = List.of(new Inner("F2", "F1", "https://idmsa.example.com/signin", true, frameForm()));
        assertThat(fill.fill(shown(FRAME_ANSWER), values()).orElseThrow().submitted()).isFalse();
        assertThat(typed).isEmpty();
    }


    @Test
    @DisplayName("제출 단추가 칸과 다른 문서에 있으면 누르지 않고 Enter 를 보낸다")
    void submitInOtherDocumentSendsEnter() {
        elements = List.of(button(0, "submit", "계속", 0));
        inners = List.of(new Inner("F2", "F1", "https://idmsa.example.com/signin", true, List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"))));

        assertThat(fill.fill(shown("{\"login\": true, \"stage\": \"credentials\", \"username\": 1000000, \"password\": 1000001, \"submit\": 0}"),
            values()).orElseThrow().submitted()).isTrue();
        assertThat(cdp.sent("Input.dispatchMouseEvent")).isEmpty();
        assertThat(sentTypes("Input.dispatchKeyEvent")).containsExactly("keyDown", "keyUp");
    }


    @Test
    @DisplayName("판단 뒤 끼워진 화면이 같은 호스트의 다른 주소로 옮겨 가면 판단한 칸을 옮겨 쓰지 않고 넣지 않는다")
    void refusesFrameThatNavigated() {
        inners = List.of(new Inner("F2", "F1", "https://idmsa.example.com/signin", true, frameForm()));
        LoginEntry entry = shown(FRAME_ANSWER);
        inners = List.of(new Inner("F2", "F1", "https://idmsa.example.com/other", true, frameForm()));
        when(judging.now(any(), any())).thenReturn(Optional.empty());

        assertThat(fill.fill(entry, values()).orElseThrow().submitted()).isFalse();
        assertThat(typed).isEmpty();
    }


    @Test
    @DisplayName("판단한 뒤 로그인 화면 주소가 바뀌어(쿼리만 달라도) 칸을 찾지 못하면 넣지 않고, 값과 주소 없이 url_changed 까닭을 WARN 한 줄로 남긴다")
    void urlChangeIsLoggedWithoutValues() {
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), button(2, "submit", "로그인", 0));
        LoginEntry entry = shown("{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"password\": 1, \"submit\": 2}");
        url = LOGIN + "?entryToken=fos-test-token";

        Judged judged = fill.fill(entry, values()).orElseThrow();

        assertThat(judged.submitted()).isFalse();
        assertThat(typed).isEmpty();
        assertThat(skipped()).containsExactly("login fill skipped reason=url_changed+judge_failed round=1 site=example.com",
            "login fill skipped reason=judge_failed round=2 site=example.com");
        assertThat(logs.list).allSatisfy(event -> assertThat(event.getFormattedMessage()).doesNotContain(USER, SECRET, "entryToken", LOGIN));
    }


    @Test
    @DisplayName("넣기 전 경계가 거절하면(비밀번호 칸 둘, https 아님) 넣지 않고 거절한 경계의 종류를 WARN 으로 남긴다")
    void refusalIsLogged() {
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), input(2, "password", "비밀번호 확인"), button(3, "submit", "로그인", 0));
        fill.fill(shown("{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"password\": 1, \"submit\": 3}"), values());
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), button(2, "submit", "로그인", 0));
        url = "http://accounts.example.com/login";
        fill.fill(shown("{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"password\": 1, \"submit\": 2}"), values());

        assertThat(skipped()).containsExactly("login fill skipped reason=field_refused_username field=username round=1 site=example.com",
            "login fill skipped reason=not_https round=1 site=example.com");
        assertThat(typed).isEmpty();
    }


    @Test
    @DisplayName("값을 넣고 제출한 흐름은 건너뛴 까닭 로그를 남기지 않는다")
    void filledLeavesNoSkipLog() {
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), button(2, "submit", "로그인", 0));

        Judged judged = fill.fill(shown("{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"password\": 1, \"submit\": 2}"), values())
            .orElseThrow();

        assertThat(judged.submitted()).isTrue();
        assertThat(skipped()).isEmpty();
    }


    @Test
    @DisplayName("칸에 초점을 주지 못하면(초점이 다른 요소로 감) 넣지 않고 화면 식이 알린 까닭과 칸 종류를 WARN 으로 남기며, 단계는 지금 화면대로 둔다")
    void focusFailureIsLoggedWithDetail() {
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), button(2, "submit", "로그인", 0));
        focusMiss = "active_div";

        Judged judged = fill.fill(shown("{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"password\": 1, \"submit\": 2}"), values())
            .orElseThrow();

        assertThat(judged.submitted()).isFalse();
        assertThat(judged.step()).isNotEqualTo(LoginStep.UNKNOWN);
        assertThat(typed).isEmpty();
        assertThat(skipped()).containsExactly("login fill skipped reason=focus_failed_active_div keep=NONE field=username round=1 site=example.com",
            "login fill skipped reason=judge_failed round=2 site=example.com");
    }


    @Test
    @DisplayName("아이디를 넣자 사이트가 칸 앞에 지우기 단추를 끼워 번호가 밀려도 비밀번호 칸과 제출 단추를 지금 화면에서 다시 찾아 넣고 제출한다")
    void refindsFieldsShiftedByTyping() {
        checkFocusTag = true;
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), button(2, "submit", "로그인", 0));
        afterType = List.of(input(0, "text", "아이디"), button(1, "button", "지우기", 0), input(2, "password", "비밀번호"), button(3, "submit", "로그인", 0));

        Judged judged = fill.fill(shown("{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"password\": 1, \"submit\": 2}"), values())
            .orElseThrow();

        assertThat(judged.submitted()).isTrue();
        assertThat(typed).containsExactly(USER, SECRET);
        assertThat(skipped()).isEmpty();
    }


    /** 다시 판단하면 이 답을 내는 대역이다. 다시 읽은 요약으로 판단한 결과다. */
    private void judgesAgain(String... answers) {
        AtomicInteger calls = new AtomicInteger();
        when(judging.again(any(), any(), any(), any())).thenAnswer(call -> {
            LoginScreenDigest read = call.getArgument(1);
            String answer = answers[Math.min(calls.getAndIncrement(), answers.length - 1)];
            return Optional.of(new JudgeSlot.Result(LoginJudgmentReader.read(answer, read).orElse(null), read, Instant.now()));
        });
    }


    private static final String CREDENTIALS = "{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"password\": 1, \"submit\": 2}";


    @Test
    @DisplayName("첫 고르기의 칸에 초점을 주지 못하면 막힌 까닭과 새 화면으로 다시 판단해 고른 칸에 두 번째에 넣고, 판단에는 값을 보내지 않는다")
    void secondPickFills() {
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), button(2, "submit", "로그인", 0));
        focusMiss = "active_div";
        focusMisses = 1;
        judgesAgain(CREDENTIALS);

        Judged judged = fill.fill(shown(CREDENTIALS), values()).orElseThrow();

        assertThat(judged.submitted()).isTrue();
        assertThat(typed).containsExactly(USER, SECRET);
        assertThat(skipped()).containsExactly("login fill skipped reason=focus_failed_active_div keep=NONE field=username round=1 site=example.com");
        ArgumentCaptor<Map<String, Object>> blocked = ArgumentCaptor.captor();
        verify(judging).again(any(), any(), blocked.capture(), any());
        assertThat(blocked.getValue()).containsEntry("reason", "focus_failed_active_div").containsEntry("field", "username").containsEntry("picked", 0)
            .containsEntry("passwordFields", 1L);
        assertThat(blocked.getValue().toString()).doesNotContain(USER, SECRET);
    }


    @Test
    @DisplayName("다시 골라도 세 번 모두 막히면 넣지 않고 지금 화면의 단계로 돌아가 카드가 화면 보기를 안내하게 한다")
    void threeBlockedRoundsGiveUp() {
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), button(2, "submit", "로그인", 0));
        focusMiss = "active_div";
        judgesAgain(CREDENTIALS);

        Judged judged = fill.fill(shown(CREDENTIALS), values()).orElseThrow();

        assertThat(judged.submitted()).isFalse();
        assertThat(typed).isEmpty();
        assertThat(skipped()).hasSize(LoginFill.ROUNDS).last().asString().contains("round=" + LoginFill.ROUNDS);
        verify(judging, times(LoginFill.ROUNDS - 1)).again(any(), any(), any(), any());
    }


    @Test
    @DisplayName("비밀번호 칸이 둘인 화면처럼 화면 전체가 원인인 거절은 다시 골라도 또 막히므로 판단을 다시 부르지 않는다")
    void screenWideRefusalDoesNotRetry() {
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), input(2, "password", "비밀번호 확인"), button(3, "submit", "로그인", 0));

        fill.fill(shown("{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"password\": 1, \"submit\": 3}"), values());

        verify(judging, times(0)).again(any(), any(), any(), any());
        assertThat(skipped()).containsExactly("login fill skipped reason=field_refused_username field=username round=1 site=example.com");
    }


    @Test
    @DisplayName("다시 판단할 때 이번 누르기의 아이디와 비밀번호를 가릴 값으로 넘긴다")
    void againReceivesTypedValues() {
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), button(2, "submit", "로그인", 0));
        focusMiss = "active_div";
        focusMisses = 1;
        judgesAgain(CREDENTIALS);

        fill.fill(shown(CREDENTIALS), values());

        ArgumentCaptor<List<String>> typedValues = ArgumentCaptor.captor();
        verify(judging).again(any(), any(), any(), typedValues.capture());
        assertThat(typedValues.getValue()).containsExactlyInAnyOrder(USER, SECRET);
    }


    @Test
    @DisplayName("비밀번호 칸 초점이 실패하면 넣기 전 번호가 아니라 실제로 넣은 아이디 칸(밀린 번호)을 비운다")
    void clearsActuallyTypedElement() {
        checkFocusTag = true;
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), button(2, "submit", "로그인", 0));
        // 아이디를 넣자 앞에 안내 단추가 끼어 아이디 칸이 1번이 되고, 비밀번호 칸은 숨어 다시 찾지 못한다
        afterType = List.of(button(0, "button", "안내", -1), input(1, "text", "아이디"), button(2, "submit", "로그인", 0));
        focusMiss = null;

        fill.fill(shown(CREDENTIALS), values());

        assertThat(cdp.sent("Runtime.evaluate")).filteredOn(sent -> String.valueOf(sent.params().get("expression")).contains("\"op\":\"clear\""))
            .first().satisfies(sent -> assertThat(String.valueOf(sent.params().get("expression"))).contains("\"ns\":[1]"));
    }


    /** 아이디, 비밀번호, 그림 글자를 함께 넣는 판단 답과 값이다. */
    private static final String WITH_CAPTCHA = "{\"login\": true, \"stage\": \"credentials\", \"username\": 0, \"password\": 1, \"submit\": 3, "
        + "\"captcha\": {\"image\": 100000, \"field\": 2}}";


    private static LoginValues withCaptcha() {
        Map<String, byte[]> sent = new LinkedHashMap<>();
        sent.put("username", USER.getBytes(StandardCharsets.UTF_8));
        sent.put("password", SECRET.getBytes(StandardCharsets.UTF_8));
        sent.put("captcha", "AB12".getBytes(StandardCharsets.UTF_8));
        return new LoginValues(sent);
    }


    @Test
    @DisplayName("세 칸을 넣는 동안 칸을 넣을 때마다 번호가 밀리고 세 번째 칸 초점이 실패하면, 실제로 넣은 아이디와 비밀번호 칸을 마지막 화면의 번호로 비운다")
    void clearsTwoShiftedFieldsWhenThirdFails() {
        checkFocusTag = true;
        LoginScreenDigest.Element image = new LoginScreenDigest.Element(100_000, "img", "", "", "c.png");
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), input(2, "text", "글자"), button(3, "submit", "로그인", 0), image);
        afterTypes.add(List.of(button(0, "button", "지우기 1", 0), input(1, "text", "아이디"), input(2, "password", "비밀번호"), input(3, "text", "글자"),
            button(4, "submit", "로그인", 0), image));
        afterTypes.add(List.of(button(0, "button", "지우기 1", 0), button(1, "button", "지우기 2", 0), input(2, "text", "아이디"), input(3, "password", "비밀번호"),
            input(4, "text", "글자"), button(5, "submit", "로그인", 0), image));
        failFocusAt = 3;

        assertThat(fill.fill(shown(WITH_CAPTCHA), withCaptcha()).orElseThrow().submitted()).isFalse();

        assertThat(typed).containsExactly(USER, SECRET);
        assertThat(cdp.sent("Runtime.evaluate")).filteredOn(sent -> String.valueOf(sent.params().get("expression")).contains("\"op\":\"clear\""))
            .first().satisfies(sent -> assertThat(String.valueOf(sent.params().get("expression"))).contains("\"ns\":[2,3]"));
    }


    @Test
    @DisplayName("그림 글자 칸의 거절은 아이디, 비밀번호와 함께 넣을 때는 고른 요소 탓이라 다시 고르고, 그림 글자만 넣는데 제출 전이거나 비밀번호 칸이 보이면 다시 고르지 않는다")
    void captchaPickableFollowsFieldBoundary() {
        LoginEntry entry = shown(CREDENTIALS);
        LoginScreenDigest withPassword = entry.shown.digest();

        assertThat(LoginFill.pickable(entry, withPassword, true, "captcha")).isTrue();
        assertThat(LoginFill.pickable(entry, withPassword, false, "captcha")).isFalse();
    }


    @Test
    @DisplayName("다시 고르는 사이 로그인 문서가 바뀌면(문서 시작 시각이 다름) 판정 식을 새 문서에서 다시 읽고 넣는다")
    void documentChangeDuringRetryRereadsForm() {
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), button(2, "submit", "로그인", 0));
        focusMiss = "active_div";
        focusMisses = 1;
        when(judging.again(any(), any(), any(), any())).thenAnswer(call -> {
            LoginScreenDigest read = call.getArgument(1);
            return Optional.of(new JudgeSlot.Result(LoginJudgmentReader.read(CREDENTIALS, read).orElse(null), read, Instant.now()));
        });
        LoginEntry entry = shown(CREDENTIALS);
        // 첫 초점이 실패한 뒤 사이트가 문서를 새로 그렸다
        cdp.onSend = () -> {
            if (focusMisses <= 0 && origin == ORIGIN) {
                origin = ORIGIN + 500;
            }
            answer();
        };

        Judged judged = fill.fill(entry, values()).orElseThrow();

        assertThat(judged.submitted()).isTrue();
        assertThat(judged.progress().submittedOrigin()).as("제출 결과는 새 문서의 시작 시각을 기준으로 기다린다").isEqualTo(ORIGIN + 500);
    }


    @Test
    @DisplayName("세 번째 칸 초점이 실패한 뒤 비우기 전에 사이트가 요소를 또 끼워도, 비우기 직전에 화면을 다시 읽어 넣은 아이디와 비밀번호 칸을 지금 번호로 비운다")
    void rereadsBeforeClearingAfterLateShift() {
        checkFocusTag = true;
        LoginScreenDigest.Element image = new LoginScreenDigest.Element(100_000, "img", "", "", "c.png");
        elements = List.of(input(0, "text", "아이디"), input(1, "password", "비밀번호"), input(2, "text", "글자"), button(3, "submit", "로그인", 0), image);
        afterTypes.add(List.of(button(0, "button", "지우기 1", 0), input(1, "text", "아이디"), input(2, "password", "비밀번호"), input(3, "text", "글자"),
            button(4, "submit", "로그인", 0), image));
        afterTypes.add(List.of(button(0, "button", "지우기 1", 0), button(1, "button", "지우기 2", 0), input(2, "text", "아이디"), input(3, "password", "비밀번호"),
            input(4, "text", "글자"), button(5, "submit", "로그인", 0), image));
        afterFocusFail = List.of(button(0, "button", "지우기 1", 0), button(1, "button", "지우기 2", 0), button(2, "button", "안내", -1),
            input(3, "text", "아이디"), input(4, "password", "비밀번호"), input(5, "text", "글자"), button(6, "submit", "로그인", 0), image);
        failFocusAt = 3;

        assertThat(fill.fill(shown(WITH_CAPTCHA), withCaptcha()).orElseThrow().submitted()).isFalse();

        assertThat(cdp.sent("Runtime.evaluate")).filteredOn(sent -> String.valueOf(sent.params().get("expression")).contains("\"op\":\"clear\""))
            .first().satisfies(sent -> assertThat(String.valueOf(sent.params().get("expression"))).contains("\"ns\":[3,4]"));
    }
}
