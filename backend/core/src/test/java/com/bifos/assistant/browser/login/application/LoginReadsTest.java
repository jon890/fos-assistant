package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.domain.BrowserHolds;
import com.bifos.assistant.browser.domain.BrowserKeys;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.FakeLoginLink;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.domain.BrowserLoginLink.Action;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.UserBrowser;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.IntStream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

@DisplayName("브라우저 서비스로 로그인 화면 읽기")
class LoginReadsTest {

    private static final Long OWNER = 7L;
    private static final String URL = "https://login.shop.example.com/signin";
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final FakeLoginLink service = new FakeLoginLink();
    private final BrowserScreenLink screens = mock(BrowserScreenLink.class);
    private final BrowserLoginHold loginHold = BrowserHolds.login();
    private LoginReads reads;
    private LoginScreens elements;


    @BeforeEach
    void setUp() {
        BrowserTabControl tabs = mock(BrowserTabControl.class);
        UserBrowser browser = UserBrowser.create(OWNER, "p7", Instant.parse("2026-12-16T00:00:00Z"));
        ReflectionTestUtils.setField(browser, "id", 11L);
        when(tabs.running(browser(OWNER))).thenReturn(Optional.of(new RunningBrowser(browser)));
        reads = new LoginReads(tabs, new BrowserUsage(), loginHold, service, screens);
        elements = new LoginScreens(mock(BrowserLoginDriver.class), reads, service, loginHold);
    }


    private static Map<String, Object> form(String url) {
        return Map.of("top", true, "url", url, "timeOrigin", 1000.5, "newPassword", false, "marked", false,
            "fields", List.of(Map.of("n", 0, "kind", "username", "empty", true, "invalid", false)));
    }


    private static Map<String, Object> screen(boolean top, String url, double origin, List<Map<String, Object>> elements, int texts) {
        Map<String, Object> screen = new LinkedHashMap<>();
        screen.put("top", top);
        screen.put("url", url);
        screen.put("title", "");
        screen.put("timeOrigin", origin);
        screen.put("texts", IntStream.range(0, texts).mapToObj(n -> Map.of("n", n, "text", "글" + n, "within", -1)).toList());
        screen.put("elements", elements);
        screen.put("frames", List.of());
        return screen;
    }


    private static Map<String, Object> input(int n) {
        return Map.of("n", n, "tag", "input", "type", "text", "label", "아이디" + n);
    }


    @Test
    @DisplayName("첫 문서는 최상위 판정과 요약이 되고, 끼워진 화면은 CDP 로 읽던 때처럼 5개까지 화면 번호를 붙여 그림 없이 요소 60개, 글 40개까지 더한다")
    void convertsFramesLikeCdpWalk() {
        List<Map<String, Object>> documents = new ArrayList<>();
        List<Map<String, Object>> frames = new ArrayList<>();
        documents.add(Map.of("id", "TOP", "url", URL, "timeOrigin", 1000.5, "loader", "L0"));
        frames.add(Map.of("frameId", "TOP", "form", form(URL), "screen", screen(true, URL, 1000.5, List.of(input(0)), 1)));
        for (int i = 1; i <= 6; i++) {
            String inner = "https://auth.shop.example.com/frame" + i;
            List<Map<String, Object>> rows = new ArrayList<>(IntStream.range(0, 70).mapToObj(LoginReadsTest::input).toList());
            rows.add(Map.of("n", 70, "tag", "img", "type", "", "label", "그림"));
            documents.add(Map.of("id", "F" + i, "parent", "TOP", "url", inner, "timeOrigin", 2000.0 + i, "loader", "L" + i));
            frames.add(Map.of("frameId", "F" + i, "form", form(inner), "screen", screen(false, inner, 2000.0 + i, rows, 50)));
        }
        JsonNode result = JSON.valueToTree(Map.of("documents", documents, "frames", frames));

        LoginScreenDigest digest = LoginReads.digest(result);

        assertThat(digest.url()).isEqualTo(URL);
        assertThat(digest.inner()).extracting(LoginScreenDigest.Inner::index).containsExactly(1, 2, 3, 4, 5);
        assertThat(digest.inner().getFirst()).isEqualTo(new LoginScreenDigest.Inner(1, "F1", "https://auth.shop.example.com/frame1", 2001.0));
        assertThat(digest.elements()).filteredOn(element -> element.frame() == 2).hasSize(LoginReads.INNER_ELEMENTS)
            .allSatisfy(element -> assertThat(element.n()).isEqualTo(2 * LoginScreenDigest.FRAME_STEP + element.localN()))
            .noneMatch(LoginScreenDigest.Element::image);
        assertThat(digest.texts()).filteredOn(text -> text.frame() == 3).hasSize(LoginReads.INNER_TEXTS);
        assertThat(digest.texts()).extracting(LoginScreenDigest.Text::n).doesNotHaveDuplicates();
        assertThat(LoginReads.top(result).form().fields()).hasSize(1);
        assertThat(LoginReads.top(result).tabUrl()).isEqualTo(URL);
    }


    @Test
    @DisplayName("로그인 화면 JSON에서 이름표와 무관하게 가림 표시를 읽고 끼워진 화면과 모델 요약에 입력값을 남기지 않는다")
    void preservesWithheldChoicesWithoutValues() {
        LoginScreenDigest digest = LoginReads.screenValue(JSON.readTree("""
            {"top":false,"url":"https://auth.example.com","timeOrigin":1000,"texts":[],"elements":[
              {"n":0,"tag":"button","label":"비공개","withheld":true,"value":"선택한원문"},
              {"n":1,"tag":"button","label":"가린 선택지"},
              {"n":2,"tag":"input","label":"입력한원문","withheld":false}
            ]}
            """), false);

        LoginScreenDigest masked = digest.masked(List.of("입력한원문"));
        assertThat(masked.elements()).extracting(LoginScreenDigest.Element::withheld).containsExactly(true, false, false);
        assertThat(masked.elements().getFirst().in(1).withheld()).isTrue();
        assertThat(JSON.writeValueAsString(masked)).contains("\"withheld\":true").doesNotContain("선택한원문", "입력한원문", "\"withheld\":false");
    }


    @Test
    @DisplayName("체크 상자의 지금 켜짐을 요약에 옮기고, 켜짐이 없는 요소는 비워 모델 입력에서 뺀다")
    void keepsCheckedState() {
        List<Map<String, Object>> rows = List.of(input(0), Map.of("n", 1, "tag", "input", "type", "checkbox", "label", "[선택] 소식 받기", "checked", true),
            Map.of("n", 2, "tag", "input", "type", "checkbox", "label", "[선택] 문자 받기", "checked", false));

        LoginScreenDigest digest = LoginReads.screenValue(JSON.valueToTree(screen(true, URL, 1000.5, rows, 0)), true);

        assertThat(digest.elements()).extracting(LoginScreenDigest.Element::checked).containsExactly(null, true, false);
        assertThat(JSON.writeValueAsString(digest.elements().get(0))).doesNotContain("checked");
        assertThat(JSON.writeValueAsString(digest.elements().get(1))).contains("\"checked\":true");
        assertThat(JSON.writeValueAsString(digest.elements().get(2))).contains("\"checked\":false");
    }


    @Test
    @DisplayName("끼워진 화면에 요소가 상한보다 많아도 비서가 누르려는 링크는 요약에 담아 로그인 화면인지 판단하게 한다")
    void keepsWantedElementOfInnerFrame() {
        String inner = "https://auth.shop.example.com/frame";
        List<Map<String, Object>> rows = new ArrayList<>(IntStream.range(0, 70).mapToObj(LoginReadsTest::input).toList());
        rows.add(Map.of("n", 70, "tag", "a", "type", "", "label", "간편 로그인"));
        Map<String, Object> screen = screen(false, inner, 2000, rows, 1);
        screen.put("refs", List.of(Map.of("ref", "f12e71", "n", 70)));
        JsonNode result = JSON.valueToTree(Map.of("documents", List.of(Map.of("url", URL)), "frames", List.of(
            Map.of("frameId", "TOP", "form", form(URL), "screen", screen(true, URL, 1000.5, List.of(input(0)), 1)),
            Map.of("frameId", "F1", "form", form(inner), "screen", screen))));

        LoginScreenDigest digest = LoginReads.digest(result);

        assertThat(digest.elements()).filteredOn(element -> element.frame() == 1).hasSize(LoginReads.INNER_ELEMENTS)
            .extracting(LoginScreenDigest.Element::label).contains("간편 로그인");
    }


    @Test
    @DisplayName("이력서 편집처럼 입력 칸이 상한보다 많은 화면도 요약을 읽고, 로그인 칸은 없는 것으로 본다")
    void readsScreenWithManyFields() {
        List<Map<String, Object>> fields = IntStream.rangeClosed(0, LoginReads.MAX_FIELDS)
            .<Map<String, Object>>mapToObj(n -> Map.of("n", n, "kind", n == 0 ? "username" : "text", "empty", false, "invalid", false)).toList();
        Map<String, Object> form = new HashMap<>(form(URL));
        form.put("fields", fields);
        service.handler = (action, request) -> FakeLoginLink.read("TOP", URL, form, screen(true, URL, 1000.5, List.of(input(0)), 1));

        Optional<LoginScreenDigest> digest = elements.digest(browser(OWNER), "T1", List.of("e3"));

        assertThat(digest).hasValueSatisfying(read -> assertThat(read.elements()).hasSize(1));
        LoginForm read = LoginReads.formValue(JSON.valueToTree(form));
        assertThat(read.fields()).isEmpty();
        assertThat(read.step(LoginForm.Progress.FRESH)).isEqualTo(LoginStep.UNKNOWN);
    }


    @Test
    @DisplayName("요약은 판정만 먼저 읽어 최상위 호스트를 알고, 그 등록 도메인과 호스트, 읽기 식의 요소 번호를 붙여 같은 탭을 다시 읽는다")
    void readsTopThenSite() {
        service.handler = (action, request) -> FakeLoginLink.read("TOP", URL, form(URL), screen(true, URL, 1000.5, List.of(input(0)), 0));

        Optional<LoginScreenDigest> digest = elements.digest(browser(OWNER), "T1", List.of("e3", "e3", "e9"));

        assertThat(digest).isPresent();
        assertThat(service.requests(Action.READ)).containsExactly(Map.of("tabId", "T1", "purpose", "work"),
            Map.of("tabId", "T1", "purpose", "work", "site", "example.com", "host", "login.shop.example.com", "refs", List.of("e3", "e9")));
        assertThat(service.calls).extracting(FakeLoginLink.Call::caller).containsOnly(BrowserScreenLink.TOOL);
    }


    @Test
    @DisplayName("로그인 흐름은 잠금이 지키는 탭만 로그인 용도로 읽고, 결제와 주문서 판정은 늘 작업 탭을 system 으로 읽는다")
    void purposeFollowsGuardAndCaller() {
        service.handler = (action, request) -> FakeLoginLink.read("TOP", URL, form(URL), screen(true, URL, 1000.5, List.of(), 0));
        loginHold.guard(BrowserKeys.browser(OWNER), "LOGIN1");

        elements.digest(browser(OWNER), "LOGIN1");
        elements.digest(browser(OWNER), "STUCK");
        elements.systemDigest(browser(OWNER), "LOGIN1");

        assertThat(service.calls).extracting(call -> call.caller() + ":" + call.request().get("tabId") + ":" + call.request().get("purpose"))
            .containsExactly("login:LOGIN1:login", "login:LOGIN1:login", "login:STUCK:work", "login:STUCK:work", "system:LOGIN1:work",
                "system:LOGIN1:work");
    }


    @Test
    @DisplayName("비서 도구가 읽는 http 나 공개 웹이 아닌 화면은 서비스가 거절해도 글 없이 쿼리를 뗀 주소만 담은 요약으로 돌려주고, 탭이 없으면 빈 값이다")
    void refusedToolReadKeepsAddressOnly() {
        when(screens.tabs(any())).thenReturn(new BrowserScreenLink.Done<>(new BrowserScreenLink.Tabs("T1", List.of(
            new BrowserScreenLink.Tab("T1", "http://login.shop.example.com/signin?next=secret"), new BrowserScreenLink.Tab("T2", "https://192.168.0.7/admin"),
            new BrowserScreenLink.Tab("T3", URL)))));

        assertThat(elements.digest(browser(OWNER), "T1", List.of())).get().satisfies(digest -> {
            assertThat(digest.url()).isEqualTo("http://login.shop.example.com/signin");
            assertThat(digest.https()).isFalse();
            assertThat(digest.elements()).isEmpty();
            assertThat(digest.texts()).isEmpty();
        });
        assertThat(elements.digest(browser(OWNER), "T2", List.of())).get().satisfies(digest -> assertThat(BrowserTabControl.nonPublicAddress(digest.url())).isTrue());
        assertThat(elements.digest(browser(OWNER), "T3", List.of())).as("https 공개 화면을 읽지 못했으면 판정하지 않는다").isEmpty();
        assertThat(elements.digest(browser(OWNER), "GONE", List.of())).isEmpty();
        assertThat(elements.digest(browser(OWNER), "T1")).as("로그인 흐름의 읽기는 주소만으로 대신하지 않는다").isEmpty();
    }
}
