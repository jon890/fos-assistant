package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthToggle;
import com.bifos.assistant.browser.login.application.dto.PaymentIdentityOutcome;
import com.bifos.assistant.browser.application.BrowserWorkPages;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequested;
import com.bifos.assistant.browser.login.domain.type.SimpleAuthWatch;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserAgentTabs;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.browser.application.BrowserHumanStops;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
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
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import java.util.Objects;
import java.util.function.BiFunction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 간편인증 카드의 화면 일을 가짜 CDP 로 본다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」). 카드 요청 판정, 값을 넣는
 * 경계, 끝 판정, 칸 비우기다. 값은 모두 지어낸 것이다.
 */
@DisplayName("간편인증 화면")
class SimpleAuthScreensTest {

    private static final Long OWNER = 7L;
    private static final URI CDP = URI.create("http://192.0.2.10:9999");
    private static final String PAGE = "https://auth.example.com/simple";
    private static final Instant SINCE = Instant.parse("2026-12-05T00:00:00Z");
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
    private List<LoginScreenDigest.Element> elements = List.of();
    private List<String> keptRadios = List.of();
    /** 누를 때마다 차례로 바뀔 화면이다. */
    private final List<List<LoginScreenDigest.Element>> afterClicks = new ArrayList<>();
    private List<Integer> authFields;
    private String url = PAGE;
    private double origin = 1001;
    private List<String> agreeChanged = List.of();
    /** 서버가 대신 누른 여는 항목이다. 열쇠는 누를 때의 문서 주소다. */
    private final Map<String, SimpleAuthPlan.Target> pressedEntries = new HashMap<>();
    private SimpleAuthScreens screens;
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final BrowserScreenLink screenLink = mock(BrowserScreenLink.class);
    private final BrowserHumanStops holds = mock(BrowserHumanStops.class);
    private final BrowserOwnership owners = mock(BrowserOwnership.class);
    /** 회수 감시에 지금 등록된 멈춤이다. 사람이 가져가면 부른다. */
    private final List<Runnable> watching = new ArrayList<>();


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
        UserBrowser browser = UserBrowser.create(OWNER, "p7", Instant.parse("2026-12-05T00:00:00Z"));
        ReflectionTestUtils.setField(browser, "id", 11L);
        when(tabs.running(browser(OWNER))).thenReturn(Optional.of(new RunningBrowser(browser, CDP)));
        when(tabs.screenSince(browser(OWNER))).thenReturn(Optional.of(SINCE));
        when(holds.watch(eq(11L), any())).thenAnswer(call -> {
            Runnable stop = call.getArgument(1);
            watching.add(stop);
            return (BrowserUsageHandle)() -> watching.remove(stop);
        });
        when(screenLink.stop(any(), any())).thenReturn(new BrowserScreenLink.Done<>(null));
        BackgroundTasks background = mock(BackgroundTasks.class);
        when(background.start(any(), any())).thenAnswer(call -> {
            call.<Runnable>getArgument(1).run();
            return null;
        });
        BrowserLoginHold hold = new BrowserLoginHold();
        LoginReads reads = new LoginReads(tabs, new BrowserUsage(), hold, service, mock(BrowserScreenLink.class));
        BrowserLoginDriver driver = new BrowserLoginDriver(tabs, hold, new BrowserUsage(),
            new BrowserAgentTabs(), new BrowserWorkPages(), reads, service, mock(SiteDisplayRefresh.class));
        screens = new SimpleAuthScreens(driver, (userId, tab, at) -> Optional.ofNullable(pressedEntries.get(at)), reads, service, tabs, screenLink, holds, owners,
            background);
        cdp.pages.add(new CdpTarget(TAB, "", PAGE));
        service.handler = this::answer;
    }


    private Object answer(BrowserLoginLink.Action action, Map<String, Object> request) {
        return switch (action) {
            case READ -> screen(request);
            case AUTH -> authenticate(request);
            case CLEAR -> Map.of("cleared", true);
            case RELEASE -> Map.of("released", true);
            case CLOSE -> {
                if (cdp.pages.removeIf(page -> page.id().equals(TAB))) {
                    cdp.closed.add(TAB);
                }
                yield Map.of("closed", true);
            }
            case TABS -> Map.of("tabs", cdp.pages.isEmpty() ? List.of() : List.of(Map.of("id", TAB, "url", url)));
            default -> null;
        };
    }


    private Object screen(Map<String, Object> request) {
        if (cdp.pages.isEmpty() || ("auth".equals(request.get("purpose")) && !url.startsWith("https://" + request.get("host") + "/"))) {
            throw new BrowserLoginLink.Refused("blocked_site");
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (LoginScreenDigest.Element element : elements) {
            Map<String, Object> row = new LinkedHashMap<>(Map.of("n", element.n(), "tag", element.tag(), "type", element.type(),
                "label", element.label(), "form", element.form(), "name", element.name(), "signature", signature(element),
                "identity", String.format("00000000-0000-4000-8000-%012d", element.n())));
            row.put("disabled", element.disabled());
            if (element.tag().equals("select")) {
                row.put("options", element.label().contains("앞자리") ? List.of("010", "011") : List.of(CARRIER, "다른통신"));
            }
            rows.add(row);
        }
        List<Map<String, Object>> refs = new ArrayList<>();
        if (request.get("refs") instanceof List<?> wanted) {
            for (Object ref : wanted) {
                int n = Integer.parseInt(String.valueOf(ref).substring(1)) - 1;
                refs.add(Map.of("ref", ref, "n", n));
            }
        }
        List<Integer> scope = authFields != null ? authFields : elements.stream().filter(el -> el.form() == 0).map(LoginScreenDigest.Element::n).toList();
        Map<String, Object> form = Map.of("top", true, "url", url, "timeOrigin", origin, "fields", List.of());
        return FakeLoginLink.read("F1", url, form, Map.of("top", true, "url", url, "timeOrigin", origin, "texts", List.of(), "elements", rows,
            "authFields", scope, "refs", refs));
    }


    private Object authenticate(Map<String, Object> request) {
        if (request.containsKey("entry") && !afterClicks.isEmpty()) {
            elements = afterClicks.removeFirst();
        }
        List<?> fields = (List<?>)request.get("fields");
        List<Object> picks = new ArrayList<>(fields);
        picks.add(request.get("app"));
        picks.add(request.get("submit"));
        for (Object pick : picks) {
            Object wanted = ((Map<?, ?>)pick).get("signature");
            if (elements.stream().filter(element -> signature(element).equals(wanted)).count() != 1) {
                throw new BrowserLoginLink.Refused("page_changed");
            }
        }
        Map<?, ?> values = (Map<?, ?>)request.get("values");
        for (Object field : fields) {
            Map<?, ?> picked = (Map<?, ?>)field;
            if ("phone_prefix".equals(picked.get("kind"))) {
                continue;
            }
            String value = new String((char[])values.get(picked.get("kind")));
            (picked.containsKey("options") ? chosen : typed).add(value);
        }
        return agreeChanged.isEmpty() ? Map.of("submitted", true, "timeOrigin", origin, "url", url, "kept_radios", keptRadios) : Map.of("submitted", false, "agree_changed", agreeChanged,
            "changed_radios", List.of(Map.of("id", "r0123456789ab", "label", "성별 남 여 → 여")));
    }


    private static String signature(LoginScreenDigest.Element element) {
        return String.format("%064x", Integer.toUnsignedLong(Objects.hash(element.tag(), element.type(), element.label(), element.name())));
    }


    private SimpleAuthPlan plan() {
        elements = simpleAuthPage();
        return screens.judge(browser(OWNER), TAB, request()).plan();
    }


    private static LoginTab tab() {
        return new LoginTab(TAB, "auth.example.com", null);
    }


    @Test
    @DisplayName("앱과 칸, 요청 단추가 화면의 요소이고 종류가 맞으면 카드로 받고, 이름과 선택지는 화면 글로 채운다")
    void judgesCardFromScreenElements() {
        elements = simpleAuthPage();

        SimpleAuthVerdict verdict = screens.judge(browser(OWNER), TAB, request());

        assertThat(verdict.kind()).isEqualTo(SimpleAuthVerdict.Kind.CARD);
        assertThat(verdict.site()).isEqualTo("example.com");
        assertThat(verdict.plan().host()).isEqualTo("auth.example.com");
        assertThat(verdict.plan().apps()).extracting(SimpleAuthPlan.Target::label).containsExactly("가짜톡", "가짜패스");
        assertThat(verdict.plan().fields()).extracting(SimpleAuthPlan.Field::kind).containsExactly("name", "phone", "rrn_back", "carrier");
        assertThat(verdict.plan().fields().get(3).options()).containsExactly(CARRIER, "다른통신");
        assertThat(verdict.plan().submit().label()).isEqualTo("인증 요청");
    }


    /** 화면의 요소를 모두 최상위가 아니라 같은 출처의 끼워진 화면에 둔다. */
    private void embedElements() {
        String frameUrl = "https://auth.example.com/embedded";
        var mapper = JsonMapper.builder().build();
        service.handler = (action, request) -> {
            var response = mapper.valueToTree(screen(request));
            var frames = (ArrayNode)response.path("frames");
            var top = (ObjectNode)frames.get(0).path("screen");
            var inner = top.deepCopy().put("top", false).put("url", frameUrl);
            for (String key : List.of("elements", "refs", "authFields")) {
                top.putArray(key);
            }
            frames.addObject().put("frameId", "F2").set("screen", inner);
            ((ArrayNode)response.path("documents")).addObject().put("id", "F2").put("parent", "F1").put("url", frameUrl)
                .put("timeOrigin", origin).put("loader", "L2");
            return response;
        };
    }


    @Test
    @DisplayName("최상위의 여는 단추를 다시 눌러야 하는 끼워진 인증 화면은 원격 화면으로 넘긴다")
    void usesRemoteWhenEmbeddedAppNeedsTopOpener() {
        elements = simpleAuthPage();
        embedElements();

        assertThat(screens.judge(browser(OWNER), TAB, request()).kind()).isEqualTo(SimpleAuthVerdict.Kind.CARD);

        pressedEntries.put(PAGE, new SimpleAuthPlan.Target(signature(button(9, "간편인증 열기")), "간편인증 열기"));
        assertThat(screens.judge(browser(OWNER), TAB, request()).kind()).isEqualTo(SimpleAuthVerdict.Kind.REMOTE);
        assertThat(service.calls).allMatch(call -> call.action() == BrowserLoginLink.Action.READ);
    }


    @Test
    @DisplayName("비서가 앱, 칸, 요청 단추와 함께 끼워진 화면 안의 여는 항목을 적으면 잘못된 요청으로 거절하지 않고 원격 화면으로 넘긴다")
    void usesRemoteWhenEntryIsEmbedded() {
        elements = new ArrayList<>(simpleAuthPage());
        elements.add(button(7, "간편인증 열기"));
        embedElements();

        SimpleAuthVerdict verdict = screens.judge(browser(OWNER), TAB, new SimpleAuthRequest(request().apps(), request().fields(), request().submit(), "e8"));

        assertThat(verdict.kind()).isEqualTo(SimpleAuthVerdict.Kind.REMOTE);
        assertThat(verdict.reason()).isEqualTo("split_frames");
    }


    @Test
    @DisplayName("끼워진 화면 안의 여는 항목은 서버가 대신 누르지 않게 빈 값으로 돌려준다")
    void doesNotReadEmbeddedEntryToPress() {
        elements = List.of(button(0, "아이디 로그인"), button(1, "간편인증"));
        assertThat(screens.entry(browser(OWNER), TAB, "e2")).as("최상위").isPresent();

        embedElements();

        assertThat(screens.entry(browser(OWNER), TAB, "e2")).as("끼워진 화면").isEmpty();
    }


    @Test
    @DisplayName("비서가 짚은 여는 항목을 그 탭에서 읽어 주소와 서명, 화면 이름표로 바꾸고, 글자 칸이거나 화면에 없는 번호이거나 https 가 아닌 화면이면 빈 값이다")
    void readsEntryToPress() {
        elements = List.of(button(0, "아이디 로그인"), button(1, "간편인증"), input(2, "text", "검색", -1));

        SimpleAuthEntry entry = screens.entry(browser(OWNER), TAB, "e2").orElseThrow();

        assertThat(entry.url()).isEqualTo(PAGE);
        assertThat(entry.target().label()).isEqualTo("간편인증");
        assertThat(entry.target().signature()).matches("[0-9a-f]{64}");
        assertThat(entry.toString()).doesNotContain("간편인증");
        assertThat(screens.entry(browser(OWNER), TAB, "e3")).as("글자 칸").isEmpty();
        assertThat(screens.entry(browser(OWNER), TAB, "e9")).as("없는 번호").isEmpty();
        url = "http://auth.example.com/simple";
        assertThat(screens.entry(browser(OWNER), TAB, "e2")).as("https 아님").isEmpty();
    }


    @Test
    @DisplayName("서버가 이 탭의 이 주소에서 대신 누른 여는 항목이 있으면 비서가 여는 항목을 적지 않아도 그 항목을 카드의 여는 항목으로 쓰고, 다른 주소의 화면에서는 쓰지 않는다")
    void usesPressedEntryAsOpener() {
        SimpleAuthPlan.Target pressed = new SimpleAuthPlan.Target("button\nbutton\n\n\n\n간편인증\n1", "간편인증");
        pressedEntries.put(PAGE, pressed);
        elements = simpleAuthPage();

        assertThat(screens.judge(browser(OWNER), TAB, request()).plan().entry()).isEqualTo(pressed);

        url = "https://auth.example.com/simple/form";
        assertThat(screens.judge(browser(OWNER), TAB, request()).plan().entry()).as("누른 뒤 다른 주소로 간 화면").isNull();
    }


    @Test
    @DisplayName("칸과 같은 양식에 목록에 없는 보이는 글자 칸이 있으면 카드 대신 원격 화면이다")
    void sendsToRemoteScreenWhenFormHasUnlistedField() {
        List<LoginScreenDigest.Element> page = new ArrayList<>(simpleAuthPage());
        page.add(input(7, "text", "이메일", 0));
        elements = page;

        assertThat(screens.judge(browser(OWNER), TAB, request()).kind()).isEqualTo(SimpleAuthVerdict.Kind.REMOTE);
    }


    @Test
    @DisplayName("양식 없는 팝업과 앱만 고르는 창은 머리 검색과 다른 로그인 칸을 제외하고 창 안의 빠진 비밀번호 칸은 원격으로 보낸다")
    void limitsFieldsToAuthLayer() {
        elements = List.of(input(0, "search", "통합검색", -1), input(1, "text", "아이디", 1), input(2, "password", "비밀번호", 1),
            button(3, "가짜톡"), input(4, "text", "이름", -1), button(5, "인증 요청"),
            new LoginScreenDigest.Element(6, "input", "password", "", "개인 정보", "", PHONE, "", -1, "", false));
        var request = new SimpleAuthRequest(List.of("e4"), List.of(new SimpleAuthRequest.Field("e5", "name")), "e6", null);
        authFields = List.of(4);
        assertThat(screens.judge(browser(OWNER), TAB, request).kind()).isEqualTo(SimpleAuthVerdict.Kind.CARD);
        authFields = List.of();
        assertThat(screens.judge(browser(OWNER), TAB, new SimpleAuthRequest(List.of("e4"), List.of(), "e6", null)).kind()).isEqualTo(SimpleAuthVerdict.Kind.CARD);
        authFields = List.of(4, 6);
        var remote = screens.judge(browser(OWNER), TAB, request);
        assertThat(remote.kind()).isEqualTo(SimpleAuthVerdict.Kind.REMOTE);
        assertThat(remote.reason()).isEqualTo("unlisted_field type=password name=other").doesNotContain(PHONE, "개인 정보");
        authFields = List.of(4, 999);
        assertThat(screens.judge(browser(OWNER), TAB, request).reason()).isEqualTo("incomplete_fields");
    }


    @Test
    @DisplayName("다른 양식의 글자 칸(사이트 검색 칸)은 카드 판정을 막지 않는다")
    void ignoresFieldsOfOtherForms() {
        List<LoginScreenDigest.Element> page = new ArrayList<>(simpleAuthPage());
        page.add(input(7, "search", "검색", 3));
        elements = page;

        assertThat(screens.judge(browser(OWNER), TAB, request()).kind()).isEqualTo(SimpleAuthVerdict.Kind.CARD);
    }


    @Test
    @DisplayName("비밀번호 칸을 주민등록번호 뒷자리가 아닌 종류로 적으면 원격 화면이다")
    void sendsSecretFieldOfOtherKindToRemoteScreen() {
        elements = simpleAuthPage();
        SimpleAuthRequest wrong = new SimpleAuthRequest(List.of("e1"), List.of(new SimpleAuthRequest.Field("e3", "name"),
            new SimpleAuthRequest.Field("e4", "phone"), new SimpleAuthRequest.Field("e5", "birth"), new SimpleAuthRequest.Field("e6", "carrier")), "e7", null);

        assertThat(screens.judge(browser(OWNER), TAB, wrong).kind()).isEqualTo(SimpleAuthVerdict.Kind.REMOTE);
    }


    @Test
    @DisplayName("화면에 없는 요소이거나 글자 칸을 앱으로 적었거나 같은 종류를 두 번 적으면 카드를 내지 않는다")
    void rejectsElementsThatDoNotFit() {
        elements = simpleAuthPage();

        SimpleAuthRequest missing = new SimpleAuthRequest(List.of("e1"), List.of(new SimpleAuthRequest.Field("e9", "name")), "e7", null);
        SimpleAuthRequest fieldAsApp = new SimpleAuthRequest(List.of("e3"), List.of(new SimpleAuthRequest.Field("e4", "phone")), "e7", null);
        SimpleAuthRequest twice = new SimpleAuthRequest(List.of("e1"), List.of(new SimpleAuthRequest.Field("e3", "name"),
            new SimpleAuthRequest.Field("e4", "name")), "e7", null);

        assertThat(screens.judge(browser(OWNER), TAB, missing).kind()).isEqualTo(SimpleAuthVerdict.Kind.INVALID);
        assertThat(screens.judge(browser(OWNER), TAB, fieldAsApp).kind()).isEqualTo(SimpleAuthVerdict.Kind.INVALID);
        assertThat(screens.judge(browser(OWNER), TAB, twice).kind()).isEqualTo(SimpleAuthVerdict.Kind.INVALID);
    }


    @Test
    @DisplayName("https 가 아니거나 내부 주소인 화면은 카드를 내지 않는다")
    void blocksNonHttpsAndInternalAddress() {
        elements = simpleAuthPage();

        url = "http://auth.example.com/simple";
        assertThat(screens.judge(browser(OWNER), TAB, request()).kind()).isEqualTo(SimpleAuthVerdict.Kind.BLOCKED);
        url = "https://10.0.0.5/simple";
        assertThat(screens.judge(browser(OWNER), TAB, request()).kind()).isEqualTo(SimpleAuthVerdict.Kind.BLOCKED);
    }


    @Test
    @DisplayName("인증 탭에서 앱을 누르고 칸에 넣고 고른 뒤 요청 단추를 누른다")
    void pressesAppFillsFieldsAndRequests() {
        SimpleAuthPlan plan = plan();

        Optional<SimpleAuthRequested> requested = screens.request(browser(OWNER), tab(), plan, "가짜패스", values());

        assertThat(requested).isPresent();
        assertThat(typed).containsExactly(NAME, PHONE, SECRET_BACK);
        assertThat(chosen).containsExactly(CARRIER);
        assertThat(service.requests(BrowserLoginLink.Action.AUTH)).hasSize(1);
    }


    /** 이름, 생년월일, 휴대폰 앞자리 고르는 칸, 나머지 번호 칸이 있는 화면이다. */
    private static List<LoginScreenDigest.Element> splitPhonePage() {
        return List.of(button(0, "가짜톡"), input(1, "text", "이름", 0), input(2, "text", "생년월일", 0), select(3, "휴대폰번호 앞자리 선택", 0),
            input(4, "text", "휴대폰 번호", 0), button(5, "인증 요청"));
    }


    private static SimpleAuthRequest splitPhoneRequest(boolean prefix) {
        List<SimpleAuthRequest.Field> fields = new ArrayList<>(List.of(new SimpleAuthRequest.Field("e2", "name"), new SimpleAuthRequest.Field("e3", "birth"),
            new SimpleAuthRequest.Field("e5", "phone")));
        if (prefix) {
            fields.add(new SimpleAuthRequest.Field("e4", "phone_prefix"));
        }
        return new SimpleAuthRequest(List.of("e1"), fields, "e6", null);
    }


    private static SimpleAuthValues splitPhoneValues(String phone) {
        return new SimpleAuthValues(new LinkedHashMap<>(Map.of("name", NAME.getBytes(StandardCharsets.UTF_8), "birth", "19000101".getBytes(StandardCharsets.UTF_8),
            "phone", phone.getBytes(StandardCharsets.UTF_8))));
    }


    @Test
    @DisplayName("휴대폰 앞자리를 고르는 칸이 있으면 카드는 이름, 생년월일, 휴대폰 번호만 묻고 요청에는 앞자리 칸을 선택지와 함께 넣는다")
    void splitsPhonePrefix() {
        elements = splitPhonePage();
        SimpleAuthVerdict verdict = screens.judge(browser(OWNER), TAB, splitPhoneRequest(true));

        assertThat(verdict.kind()).isEqualTo(SimpleAuthVerdict.Kind.CARD);
        assertThat(verdict.plan().fields()).extracting(SimpleAuthPlan.Field::kind).containsExactly("name", "birth", "phone");
        assertThat(verdict.plan().kinds()).doesNotContain("phone_prefix");
        SimpleAuthPlan sealed = SimpleAuthPlan.parse(verdict.plan().json()).orElseThrow();
        assertThat(sealed).isEqualTo(verdict.plan());

        assertThat(screens.request(browser(OWNER), tab(), sealed, "가짜톡", splitPhoneValues("010-0000-1234"))).isPresent();

        Map<String, Object> sent = service.requests(BrowserLoginLink.Action.AUTH).getFirst();
        assertThat((List<?>)sent.get("fields")).extracting(field -> String.valueOf(((Map<?, ?>)field).get("kind"))).containsExactly("name", "birth", "phone", "phone_prefix");
        assertThat(((Map<?, ?>)((List<?>)sent.get("fields")).get(3)).get("options")).isEqualTo(List.of("010", "011"));
        assertThat(((Map<?, ?>)sent.get("values")).keySet()).isEqualTo(Set.of("name", "birth", "phone"));
        assertThat(typed).as("구분 기호를 뺀 번호 하나를 보낸다").contains(PHONE);
    }


    @Test
    @DisplayName("휴대폰 앞자리 칸을 빠뜨리면 카드로 받지 않고 그 칸의 이름표를 짧게 알린다")
    void tellsMissingSelect() {
        elements = splitPhonePage();

        SimpleAuthVerdict verdict = screens.judge(browser(OWNER), TAB, splitPhoneRequest(false));

        assertThat(verdict.kind()).isEqualTo(SimpleAuthVerdict.Kind.MISSING_SELECT);
        assertThat(verdict.plan()).isNull();
        assertThat(verdict.reason()).isEqualTo("휴대폰번호 앞자리 선택");

        List<LoginScreenDigest.Element> longLabel = new ArrayList<>(splitPhonePage());
        longLabel.set(3, select(3, "앞자리\n<b>" + "가".repeat(70), 0));
        elements = longLabel;
        assertThat(screens.judge(browser(OWNER), TAB, splitPhoneRequest(false)).reason()).hasSize(40).doesNotContain("\n", "<");
    }


    @Test
    @DisplayName("빠진 고를 칸이 꺼져 있으면 비서에게 더하라고 하지 않고 사람이 화면에서 하게 넘긴다")
    void handsOffDisabledSelect() {
        List<LoginScreenDigest.Element> disabled = new ArrayList<>(splitPhonePage());
        disabled.set(3, new LoginScreenDigest.Element(3, "select", "", "", "휴대폰번호 앞자리 선택", "", "", "", 0, "", true));
        elements = disabled;

        SimpleAuthVerdict verdict = screens.judge(browser(OWNER), TAB, splitPhoneRequest(false));

        assertThat(verdict.kind()).isEqualTo(SimpleAuthVerdict.Kind.REMOTE);
        assertThat(verdict.reason()).isEqualTo("disabled_select");
    }


    @Test
    @DisplayName("앞자리로 적은 요소가 고를 칸이 아니거나 나머지 번호 칸이 없으면 잘못된 요소로 거절한다")
    void rejectsPrefixThatDoesNotFit() {
        elements = splitPhonePage();
        SimpleAuthRequest noPhone = new SimpleAuthRequest(List.of("e1"), List.of(new SimpleAuthRequest.Field("e4", "phone_prefix")), "e6", null);
        SimpleAuthRequest textPrefix = new SimpleAuthRequest(List.of("e1"), List.of(new SimpleAuthRequest.Field("e5", "phone_prefix")), "e6", null);

        assertThat(screens.judge(browser(OWNER), TAB, noPhone).kind()).isEqualTo(SimpleAuthVerdict.Kind.INVALID);
        assertThat(screens.judge(browser(OWNER), TAB, textPrefix).kind()).isEqualTo(SimpleAuthVerdict.Kind.INVALID);
    }


    @Test
    @DisplayName("휴대폰 번호가 11자리가 아니거나 앞자리가 선택지에 없으면 요청을 보내지 않는다")
    void doesNotSendPhoneThatCannotBeSplit() {
        elements = splitPhonePage();
        SimpleAuthPlan plan = screens.judge(browser(OWNER), TAB, splitPhoneRequest(true)).plan();

        for (String phone : List.of("0100001234", "01900001234")) {
            assertThat(screens.request(browser(OWNER), tab(), plan, "가짜톡", splitPhoneValues(phone))).as(phone).isEmpty();
        }
        assertThat(service.requests(BrowserLoginLink.Action.AUTH)).isEmpty();
    }


    @Test
    @DisplayName("본인 정보 칸 없이 앱만 고르고 요청하는 화면도 카드로 받아 앱과 요청 단추를 누른다")
    void requestsOnScreenWithoutFields() {
        elements = List.of(button(0, "가짜톡"), button(1, "가짜패스"), button(2, "인증 요청"));
        SimpleAuthVerdict verdict = screens.judge(browser(OWNER), TAB, new SimpleAuthRequest(List.of("e1", "e2"), List.of(), "e3", null));
        assertThat(verdict.kind()).isEqualTo(SimpleAuthVerdict.Kind.CARD);

        Optional<SimpleAuthRequested> requested = screens.request(browser(OWNER), tab(), verdict.plan(), "가짜패스", new SimpleAuthValues(Map.of()));

        assertThat(requested).isPresent();
        assertThat(typed).isEmpty();
        assertThat(service.requests(BrowserLoginLink.Action.AUTH)).hasSize(1);
    }


    @Test
    @DisplayName("인증 탭이 판정 때와 다른 호스트면 값을 넣지 않는다")
    void doesNotFillOnOtherHost() {
        SimpleAuthPlan plan = plan();
        url = "https://other.example.com/simple";

        assertThat(screens.request(browser(OWNER), tab(), plan, "가짜톡", values())).isEmpty();
        assertThat(typed).isEmpty();
        assertThat(chosen).isEmpty();
    }


    @Test
    @DisplayName("인증 탭이 https 가 아니거나 내부 주소면 값을 넣지 않는다")
    void doesNotFillOnNonHttpsOrInternalAddress() {
        SimpleAuthPlan plan = plan();

        url = "http://auth.example.com/simple";
        assertThat(screens.request(browser(OWNER), tab(), plan, "가짜톡", values())).isEmpty();
        assertThat(typed).isEmpty();
    }


    @Test
    @DisplayName("요청 단추나 칸이 새 문서에서 다시 잡히지 않으면 값을 넣지 않는다")
    void doesNotFillWhenElementsAreNotFoundAgain() {
        SimpleAuthPlan plan = plan();
        elements = simpleAuthPage().subList(0, 6);

        assertThat(screens.request(browser(OWNER), tab(), plan, "가짜톡", values())).isEmpty();
        assertThat(typed).isEmpty();
        assertThat(service.requests(BrowserLoginLink.Action.AUTH)).hasSize(1);
    }


    @Test
    @DisplayName("간편인증 화면이 탭 전환 뒤에 있으면 여는 단추를 먼저 누르고 다시 찾아 넣는다")
    void pressesEntryBeforeFilling() {
        List<LoginScreenDigest.Element> page = new ArrayList<>(simpleAuthPage());
        page.add(button(7, "간편인증"));
        elements = page;
        SimpleAuthRequest withEntry = new SimpleAuthRequest(request().apps(), request().fields(), "e7", "e8");
        SimpleAuthPlan plan = screens.judge(browser(OWNER), TAB, withEntry).plan();
        // 새 문서에는 여는 단추만 있고, 누르면 간편인증 화면이 나온다
        elements = List.of(button(0, "간편인증"));
        afterClicks.add(page);

        Optional<SimpleAuthRequested> requested = screens.request(browser(OWNER), tab(), plan, "가짜톡", values());

        assertThat(requested).isPresent();
        assertThat(typed).containsExactly(NAME, PHONE, SECRET_BACK);
        assertThat(service.requests(BrowserLoginLink.Action.AUTH)).singleElement().satisfies(request -> assertThat(request).containsKey("entry"));
    }


    @Test
    @DisplayName("칸과 요청 단추가 사라지고 문서가 바뀌면 끝이고, 칸이 남았거나 문서가 그대로면 승인을 기다린다")
    void watchesForTheEnd() {
        SimpleAuthPlan plan = plan();
        SimpleAuthRequested requested = new SimpleAuthRequested(origin, PAGE, "F1", false);

        assertThat(screens.watch(browser(OWNER), tab(), plan, requested)).isEqualTo(SimpleAuthWatch.WAITING);

        elements = List.of(button(0, "닫기"));
        assertThat(screens.watch(browser(OWNER), tab(), plan, requested)).isEqualTo(SimpleAuthWatch.WAITING);

        origin = 2002;
        url = "https://auth.example.com/home";
        assertThat(screens.watch(browser(OWNER), tab(), plan, requested)).isEqualTo(SimpleAuthWatch.DONE);

        cdp.pages.clear();
        assertThat(screens.watch(browser(OWNER), tab(), plan, requested)).isEqualTo(SimpleAuthWatch.GONE);
    }


    /** 요청 단추까지 갔는지 모른 채 {@code login.auth} 의 응답만 잃는다. 나머지 동작은 그대로 답한다. */
    private void loseAuthReply() {
        service.handler = (action, request) -> {
            if (action == BrowserLoginLink.Action.AUTH) {
                throw new IllegalStateException("login operation failed");
            }
            return answer(action, request);
        };
    }


    @Test
    @DisplayName("요청을 보낸 뒤 응답을 잃으면 실패로 보지 않고 보냈는지 모름으로 남기며 다시 보내지 않는다")
    void keepsUnsureWhenReplyIsLost() {
        SimpleAuthPlan plan = plan();
        loseAuthReply();

        Optional<SimpleAuthRequested> requested = screens.request(browser(OWNER), tab(), plan, "가짜톡", values());

        assertThat(requested).contains(new SimpleAuthRequested(origin, PAGE, "F1", true));
        assertThat(screens.watch(browser(OWNER), tab(), plan, requested.orElseThrow())).as("화면이 그대로").isEqualTo(SimpleAuthWatch.WAITING);
        elements = List.of(button(0, "닫기"));
        origin = 2002;
        url = "https://auth.example.com/home";
        assertThat(screens.watch(browser(OWNER), tab(), plan, requested.orElseThrow())).as("요청이 가서 화면이 넘어감").isEqualTo(SimpleAuthWatch.DONE);
        assertThat(service.requests(BrowserLoginLink.Action.AUTH)).hasSize(1);
    }


    @Test
    @DisplayName("끼워진 인증 화면에서 요청하다 응답을 잃으면 최상위가 아니라 그 프레임의 문서로 모름을 남기고, 그 프레임이 바뀔 때까지 승인을 기다린다")
    void keepsUnsureOnRequestedFrame() {
        elements = simpleAuthPage();
        embedElements();
        SimpleAuthPlan plan = screens.judge(browser(OWNER), TAB, request()).plan();
        var embedded = service.handler;
        service.handler = (action, request) -> {
            if (action == BrowserLoginLink.Action.AUTH) {
                throw new IllegalStateException("login operation failed");
            }
            return embedded.apply(action, request);
        };

        Optional<SimpleAuthRequested> requested = screens.request(browser(OWNER), tab(), plan, "가짜톡", values());

        assertThat(requested).contains(new SimpleAuthRequested(origin, "https://auth.example.com/embedded", "F2", true));
        assertThat(service.requests(BrowserLoginLink.Action.AUTH)).singleElement().satisfies(sent -> assertThat(sent).containsEntry("frameId", "F2"));
        elements = List.of();
        assertThat(watchWithFrame(embedded, plan, requested.orElseThrow(), "timeOrigin", origin)).as("칸은 없지만 그 프레임은 그대로").isEqualTo(SimpleAuthWatch.WAITING);
        assertThat(watchWithFrame(embedded, plan, requested.orElseThrow(), "timeOrigin", origin + 1)).as("그 프레임만 새로 열림").isEqualTo(SimpleAuthWatch.DONE);
        assertThat(watchWithFrame(embedded, plan, requested.orElseThrow(), "url", "https://auth.example.com/done")).as("그 프레임의 주소만 바뀜")
            .isEqualTo(SimpleAuthWatch.DONE);
    }


    /** 최상위 문서는 그대로 두고 끼워진 화면(F2)의 문서 값 하나만 바꾼 화면에서 승인을 지켜본 결과다. */
    private SimpleAuthWatch watchWithFrame(BiFunction<BrowserLoginLink.Action, Map<String, Object>, Object> embedded, SimpleAuthPlan plan,
        SimpleAuthRequested requested, String key, Object value) {
        service.handler = (action, request) -> {
            ObjectNode response = (ObjectNode)embedded.apply(action, request);
            var changed = JsonMapper.builder().build().valueToTree(value);
            ((ObjectNode)response.path("documents").get(1)).set(key, changed);
            ((ObjectNode)response.path("frames").get(1).path("screen")).set(key, changed);
            return response;
        };
        return screens.watch(browser(OWNER), tab(), plan, requested);
    }


    @Test
    @DisplayName("서비스가 시간 초과로 답하면 이미 눌렀을 수 있으므로 보냈는지 모름으로 남기고 다시 보내지 않는다")
    void keepsUnsureWhenServiceTimesOut() {
        SimpleAuthPlan plan = plan();
        service.handler = (action, request) -> {
            if (action == BrowserLoginLink.Action.AUTH) {
                throw new BrowserLoginLink.Refused("timeout");
            }
            return answer(action, request);
        };

        assertThat(screens.request(browser(OWNER), tab(), plan, "가짜톡", values())).contains(new SimpleAuthRequested(origin, PAGE, "F1", true));
        assertThat(service.requests(BrowserLoginLink.Action.AUTH)).hasSize(1);
    }


    @Test
    @DisplayName("서비스가 누르기 전에 거절했으면 보내지 못한 것으로 본다")
    void isNotSentWhenServiceRefuses() {
        SimpleAuthPlan plan = plan();
        service.handler = (action, request) -> {
            if (action == BrowserLoginLink.Action.AUTH) {
                throw new BrowserLoginLink.Refused("login_failed");
            }
            return answer(action, request);
        };

        assertThat(screens.request(browser(OWNER), tab(), plan, "가짜톡", values())).isEmpty();
    }


    @Test
    @DisplayName("서비스가 답하지 않아 인증 탭을 읽지 못하면 탭이 닫힌 것과 나누어 알린다")
    void tellsUnreadFromGone() {
        SimpleAuthPlan plan = plan();
        service.handler = (action, request) -> {
            throw new IllegalStateException("login operation failed");
        };

        assertThat(screens.watch(browser(OWNER), tab(), plan, new SimpleAuthRequested(origin, PAGE, "F1", true))).isEqualTo(SimpleAuthWatch.UNREAD);
    }


    @Test
    @DisplayName("끼워진 인증 화면에서 요청하면 그 프레임의 문서가 바뀔 때까지 승인을 기다린다")
    void watchesRequestedFrame() {
        SimpleAuthPlan plan = plan();
        elements = List.of();
        String frameUrl = "https://auth.example.com/embedded";
        double[] frameOrigin = {1002};
        var mapper = JsonMapper.builder().build();
        service.handler = (action, request) -> {
            var response = mapper.valueToTree(screen(request));
            ((ArrayNode)response.path("documents")).add(mapper.valueToTree(Map.of("id", "F2", "parent", "F1", "url", frameUrl,
                "timeOrigin", frameOrigin[0], "loader", "L2")));
            ((ArrayNode)response.path("frames")).add(mapper.valueToTree(Map.of("frameId", "F2", "screen", Map.of("top", false, "url", frameUrl,
                "timeOrigin", frameOrigin[0], "texts", List.of(), "elements", List.of()))));
            return response;
        };
        SimpleAuthRequested requested = new SimpleAuthRequested(frameOrigin[0], frameUrl, "F2", false);

        assertThat(screens.watch(browser(OWNER), tab(), plan, requested)).isEqualTo(SimpleAuthWatch.WAITING);
        frameOrigin[0]++;
        assertThat(screens.watch(browser(OWNER), tab(), plan, requested)).isEqualTo(SimpleAuthWatch.DONE);
    }


    @Test
    @DisplayName("비우고 닫기는 인증 탭의 글자 칸과 고를 칸을 모두 비운 뒤 탭을 닫는다")
    void clearsEveryFieldAndClosesTab() {
        elements = simpleAuthPage();

        assertThat(screens.clearAndClose(browser(OWNER), tab())).isTrue();

        assertThat(service.requests(BrowserLoginLink.Action.CLEAR)).singleElement().satisfies(request -> assertThat(request).containsEntry("purpose", "auth"));
        assertThat(cdp.closed).containsExactly(TAB);
    }


    @Test
    @DisplayName("끝난 인증 탭은 서비스에 일반 탭으로 바꿔 달라고 하고, 값이 든 문서가 남아 거절해도 던지거나 닫지 않는다")
    void returnsTabToWork() {
        service.handler = (action, request) -> Map.of("released", true);
        screens.backToWork(browser(OWNER), tab());
        service.handler = (action, request) -> {
            throw new BrowserLoginLink.Refused("page_changed");
        };
        screens.backToWork(browser(OWNER), tab());

        assertThat(service.requests(BrowserLoginLink.Action.RELEASE)).hasSize(2)
            .allSatisfy(request -> assertThat(request).containsOnly(Map.entry("tabId", TAB), Map.entry("purpose", "auth")));
        assertThat(cdp.closed).isEmpty();
    }


    @Test
    @DisplayName("판정한 요소 글과 예외 글에 넣은 값이 없다")
    void keepsValuesOutOfPlanText() {
        SimpleAuthPlan plan = plan();
        screens.request(browser(OWNER), tab(), plan, "가짜톡", values());

        assertThat(plan.json()).doesNotContain(SECRET_BACK, NAME, PHONE);
        assertThat(plan.toString()).doesNotContain("가짜톡");
        assertThat(values().toString()).doesNotContain(SECRET_BACK);
    }


    @Test
    @DisplayName("화면에 동의 칸이 있는데 비서가 고르지 않았으면 카드 대신 칸을 알리고, 고른 필수 동의만 계획과 요청에 담는다")
    void asksWhichTogglesAreRequired() {
        elements = new ArrayList<>(simpleAuthPage());
        elements.add(input(20, "checkbox", "[필수] 개인정보 수집 이용", 0));
        elements.add(input(21, "checkbox", "[선택] 소식 받기", 0));
        SimpleAuthRequest first = request();

        SimpleAuthVerdict asked = screens.judge(browser(OWNER), TAB, first);
        assertThat(asked.kind()).isEqualTo(SimpleAuthVerdict.Kind.MISSING_AGREE);
        assertThat(asked.toggles()).extracting(SimpleAuthToggle::label).containsExactly("[필수] 개인정보 수집 이용", "[선택] 소식 받기");

        assertThat(judged(first, List.of()).plan().agree()).as("켤 것이 없음").isEmpty();
        assertThat(judged(first, List.of("c000000000000")).kind()).as("화면에 없는 번호").isEqualTo(SimpleAuthVerdict.Kind.INVALID);
        SimpleAuthPlan plan = judged(first, List.of(asked.toggles().getFirst().id())).plan();
        assertThat(plan.agree()).extracting(SimpleAuthPlan.Target::label).containsExactly("[필수] 개인정보 수집 이용");
        assertThat(SimpleAuthPlan.parse(plan.json())).contains(plan);

        assertThat(screens.request(browser(OWNER), tab(), plan, plan.apps().getFirst().label(), values())).isPresent();
        assertThat((List<?>)service.requests(BrowserLoginLink.Action.AUTH).getFirst().get("agree")).hasSize(1);

        agreeChanged = List.of("[선택] 소식 받기");
        assertThat(screens.request(browser(OWNER), tab(), plan, plan.apps().getFirst().label(), values()).orElseThrow())
            .as("고르지 않은 동의가 켜져 멈춘 답은 갔는지 모르는 요청이 아니다").isEqualTo(SimpleAuthRequested.stopped(agreeChanged,
                List.of(new SimpleAuthToggle("r0123456789ab", "성별 남 여 → 여"))));
    }


    @Test
    @DisplayName("켜진 채 보낼 라디오는 번호만 요청에 넣고, 서비스가 정말 켜진 채 보냈다고 한 것만 이름과 함께 돌려주며, 없으면 요청에 넣지 않는다")
    void passesAcceptedRadios() {
        elements = simpleAuthPage();
        SimpleAuthRequest first = request();
        SimpleAuthPlan.Radio gender = new SimpleAuthPlan.Radio("r0123456789ab", "성별 남 여 → 여");
        SimpleAuthPlan plan = judged(first, List.of()).plan().withRadios(List.of(gender, new SimpleAuthPlan.Radio("r999999999999", "내외국인 → 내국인")));
        assertThat(SimpleAuthPlan.parse(plan.json())).contains(plan);

        keptRadios = List.of("r0123456789ab");
        SimpleAuthRequested sent = screens.request(browser(OWNER), tab(), plan, plan.apps().getFirst().label(), values()).orElseThrow();
        assertThat(service.requests(BrowserLoginLink.Action.AUTH).getFirst()).containsEntry("radios", List.of("r0123456789ab", "r999999999999"));
        assertThat(sent.keptRadios()).containsExactly(gender);
        assertThat(sent.asUnsure().keptRadios()).as("갔는지 모르게 돼도 남는다").containsExactly(gender);

        SimpleAuthPlan none = judged(first, List.of()).plan();
        screens.request(browser(OWNER), tab(), none, none.apps().getFirst().label(), values());
        assertThat(service.requests(BrowserLoginLink.Action.AUTH).getLast()).doesNotContainKey("radios");
    }


    private SimpleAuthVerdict judged(SimpleAuthRequest first, List<String> agree) {
        return screens.judge(browser(OWNER), TAB, new SimpleAuthRequest(first.apps(), first.fields(), first.submit(), first.entry(), agree));
    }


    private static SimpleAuthRequest paymentRequest() {
        return new SimpleAuthRequest(List.of(), List.of(new SimpleAuthRequest.Field("e1", "phone"), new SimpleAuthRequest.Field("e2", "birth")), "e3", null);
    }


    private static Optional<SimpleAuthValues> paymentValues() {
        return Optional.of(new SimpleAuthValues(Map.of("phone", PHONE.getBytes(StandardCharsets.UTF_8), "birth", "900101".getBytes(StandardCharsets.UTF_8))));
    }


    /** 켜기 전에 기록하라고 받은 약관 이름이다. */
    private final List<String> agreed = new ArrayList<>();


    @Test
    @DisplayName("승인한 결제 창에서는 새 로그인 창을 열지 않고 그 탭의 휴대폰 번호와 생년월일 칸에 넣어 요청한다")
    void fillsPaymentWindow() {
        elements = List.of(input(0, "tel", "휴대폰 번호", 0), input(1, "text", "생년월일", 0), button(2, "결제 요청"));
        var sent = new ArrayList<Map<String, Object>>();
        service.handler = (action, request) -> {
            if (action != BrowserLoginLink.Action.AUTH) {
                return answer(action, request);
            }
            sent.add(new HashMap<>(request));
            ((Map<?, ?>)request.get("values")).values().forEach(value -> typed.add(new String((char[])value)));
            return Map.of("submitted", true);
        };

        assertThat(screens.requestPayment(browser(OWNER), TAB, String.valueOf(origin), SINCE, paymentRequest(), List.of(), agreed::addAll, SimpleAuthScreensTest::paymentValues)).isEqualTo(PaymentIdentityOutcome.REQUESTED);

        assertThat(typed).containsExactlyInAnyOrder(PHONE, "900101");
        assertThat(sent).singleElement().satisfies(request -> assertThat(request).containsEntry("purpose", "payment").containsEntry("tabId", TAB)
            .doesNotContainKeys("app", "entry", "consent"));
    }


    @Test
    @DisplayName("비서가 고른 필수 약관의 체크 칸만 함께 보내고, 체크 칸이 아닌 요소를 적으면 저장한 값을 꺼내지 않는다")
    void sendsOnlyPickedTerms() {
        elements = List.of(input(0, "tel", "휴대폰 번호", 0), input(1, "text", "생년월일", 0), button(2, "결제 요청"), input(3, "checkbox", "[필수] 결제 이용약관", 0),
            input(4, "checkbox", "[선택] 혜택 소식 받기", 0), button(5, "약관 보기"));
        var sent = new ArrayList<Map<String, Object>>();
        service.handler = (action, request) -> {
            if (action != BrowserLoginLink.Action.AUTH) {
                return answer(action, request);
            }
            sent.add(new HashMap<>(request));
            return Map.of("submitted", true);
        };

        assertThat(screens.requestPayment(browser(OWNER), TAB, String.valueOf(origin), SINCE, paymentRequest(), List.of("e6"), agreed::addAll, () -> {
            throw new AssertionError("값을 꺼내지 않는다");
        })).isEqualTo(PaymentIdentityOutcome.INVALID);
        assertThat(sent).isEmpty();
        assertThat(agreed).as("켜지 않을 약관은 기록하지 않는다").isEmpty();
        assertThat(screens.requestPayment(browser(OWNER), TAB, String.valueOf(origin), SINCE, paymentRequest(), List.of("e4"), names -> {
            throw new IllegalStateException("기록하지 못했다");
        }, () -> {
            throw new AssertionError("값을 꺼내지 않는다");
        })).isEqualTo(PaymentIdentityOutcome.UNREADABLE);
        assertThat(sent).as("기록하지 못하면 켜지 않는다").isEmpty();
        assertThat(screens.requestPayment(browser(OWNER), TAB, String.valueOf(origin), SINCE, paymentRequest(), List.of("e4"), agreed::addAll, SimpleAuthScreensTest::paymentValues)).isEqualTo(PaymentIdentityOutcome.REQUESTED);

        assertThat(sent).singleElement().satisfies(request -> assertThat((List<?>)request.get("agree")).singleElement()
            .satisfies(term -> assertThat(((Map<?, ?>)term).get("n")).isEqualTo(3)));
        assertThat(agreed).containsExactly("[필수] 결제 이용약관");
    }


    @Test
    @DisplayName("결제 창에 비밀번호나 적지 않은 글자 칸이 있거나 요소가 맞지 않으면 저장한 값을 꺼내지 않는다")
    void refusesPaymentWindowBeforeOpeningValues() {
        var opened = new ArrayList<String>();
        Supplier<Optional<SimpleAuthValues>> opening = () -> {
            opened.add("opened");
            return paymentValues();
        };
        elements = List.of(input(0, "tel", "휴대폰 번호", 0), input(1, "password", "생년월일", 0), button(2, "결제 요청"));
        assertThat(screens.requestPayment(browser(OWNER), TAB, String.valueOf(origin), SINCE, paymentRequest(), List.of(), agreed::addAll, opening)).isEqualTo(PaymentIdentityOutcome.UNFIT);
        elements = List.of(input(0, "tel", "휴대폰 번호", 0), input(1, "text", "생년월일", 0), button(2, "결제 요청"), input(3, "text", "인증번호", 0));
        assertThat(screens.requestPayment(browser(OWNER), TAB, String.valueOf(origin), SINCE, paymentRequest(), List.of(), agreed::addAll, opening)).isEqualTo(PaymentIdentityOutcome.UNFIT);
        elements = List.of(input(0, "tel", "휴대폰 번호", 0), input(1, "text", "생년월일", 0), input(2, "text", "이름", 0));
        assertThat(screens.requestPayment(browser(OWNER), TAB, String.valueOf(origin), SINCE, paymentRequest(), List.of(), agreed::addAll, opening)).isEqualTo(PaymentIdentityOutcome.INVALID);
        elements = List.of(input(0, "tel", "휴대폰 번호", 0), input(1, "text", "생년월일", 0), button(2, "결제 요청"));
        String judged = String.valueOf(origin);
        origin = origin + 1;
        assertThat(screens.requestPayment(browser(OWNER), TAB, judged, SINCE, paymentRequest(), List.of(), agreed::addAll, opening)).as("결제 문서로 확인한 뒤 다른 문서로 바뀌었다")
            .isEqualTo(PaymentIdentityOutcome.UNREADABLE);
        url = "http://auth.example.com/simple";
        assertThat(screens.requestPayment(browser(OWNER), TAB, String.valueOf(origin), SINCE, paymentRequest(), List.of(), agreed::addAll, opening)).isEqualTo(PaymentIdentityOutcome.UNFIT);

        assertThat(opened).isEmpty();
    }


    @Test
    @DisplayName("결제 창에 보낸 뒤 실패하면 page_changed 를 비롯해 어느 code 여도 요청됐는지 모른다고 알리고, 값이 없으면 보내지 않는다")
    void paymentFailureAfterSendingIsUnsure() {
        elements = List.of(input(0, "tel", "휴대폰 번호", 0), input(1, "text", "생년월일", 0), button(2, "결제 요청"));
        var sends = new ArrayList<String>();
        var code = new AtomicReference<String>();
        service.handler = (action, request) -> {
            if (action != BrowserLoginLink.Action.AUTH) {
                return answer(action, request);
            }
            sends.add("sent");
            throw new BrowserLoginLink.Refused(code.get());
        };

        assertThat(screens.requestPayment(browser(OWNER), TAB, String.valueOf(origin), SINCE, paymentRequest(), List.of(), agreed::addAll, Optional::empty)).isEqualTo(PaymentIdentityOutcome.NO_IDENTITY);
        assertThat(sends).isEmpty();
        for (String refused : List.of("timeout", "page_changed", "invalid_login_request")) {
            sends.clear();
            code.set(refused);
            assertThat(screens.requestPayment(browser(OWNER), TAB, String.valueOf(origin), SINCE, paymentRequest(), List.of(), agreed::addAll, SimpleAuthScreensTest::paymentValues)).as(refused)
                .isEqualTo(PaymentIdentityOutcome.UNSURE);
            assertThat(sends).as(refused).hasSize(1);
        }
    }


    /** 사람이 「직접 할게요」 로 가져간다. */
    private void takeOver() {
        when(owners.human(OWNER)).thenReturn(true);
        List.copyOf(watching).forEach(Runnable::run);
    }


    @Test
    @DisplayName("화면을 읽는 동안 사람이 브라우저를 가져갔으면 저장한 값을 꺼내지 않고 결제 창에 아무것도 보내지 않는다")
    void doesNotOpenValuesAfterHumanTookBrowser() {
        elements = paymentElements();
        var opened = new ArrayList<String>();
        var sends = countSends(() -> {
        });
        var answering = service.handler;
        service.handler = (action, request) -> {
            takeOver();
            return answering.apply(action, request);
        };

        assertThat(screens.requestPayment(browser(OWNER), TAB, String.valueOf(origin), SINCE, paymentRequest(), List.of(), agreed::addAll, () -> {
            opened.add("opened");
            return paymentValues();
        })).isEqualTo(PaymentIdentityOutcome.TAKEN);
        assertThat(opened).isEmpty();
        assertThat(sends).isEmpty();
        assertThat(watching).as("끝나면 감시를 뺀다").isEmpty();
    }


    @Test
    @DisplayName("필수 약관이 있는 결제 창에서 사람이 가져갔으면 약관을 기록하지도 켜지도 않고, 기록하는 동안 가져가도 값을 꺼내지 않으며, 보낼 때는 약관과 멈춤 번호를 함께 보낸다")
    void doesNotAgreeToTermsAfterHumanTookBrowser() {
        elements = List.of(input(0, "tel", "휴대폰 번호", 0), input(1, "text", "생년월일", 0), button(2, "결제 요청"), input(3, "checkbox", "[필수] 결제 이용약관", 0));
        var requests = new ArrayList<Map<String, Object>>();
        service.handler = (action, request) -> {
            if (action != BrowserLoginLink.Action.AUTH) {
                return answer(action, request);
            }
            requests.add(new HashMap<>(request));
            return Map.of("submitted", true);
        };
        Supplier<Optional<SimpleAuthValues>> unopened = () -> {
            throw new AssertionError("값을 꺼내지 않는다");
        };

        when(owners.human(OWNER)).thenReturn(true);
        assertThat(screens.requestPayment(browser(OWNER), TAB, String.valueOf(origin), SINCE, paymentRequest(), List.of("e4"), agreed::addAll, unopened))
            .isEqualTo(PaymentIdentityOutcome.TAKEN);
        assertThat(agreed).as("이미 가져갔으면 켜겠다고 기록하지 않는다").isEmpty();
        when(owners.human(OWNER)).thenReturn(false);
        assertThat(screens.requestPayment(browser(OWNER), TAB, String.valueOf(origin), SINCE, paymentRequest(), List.of("e4"), names -> takeOver(), unopened))
            .as("기록하는 동안 가져갔다").isEqualTo(PaymentIdentityOutcome.TAKEN);
        assertThat(requests).isEmpty();

        when(owners.human(OWNER)).thenReturn(false);
        assertThat(screens.requestPayment(browser(OWNER), TAB, String.valueOf(origin), SINCE, paymentRequest(), List.of("e4"), agreed::addAll, SimpleAuthScreensTest::paymentValues))
            .isEqualTo(PaymentIdentityOutcome.REQUESTED);
        assertThat(requests).singleElement().satisfies(request -> assertThat(request).containsKeys("agree", "actId"));
        // 약관과 요청 단추로 이어지는 화면은 결제의 다음 단계라 비서가 옮긴 것으로 세지 않는다
        verify(tabs, never()).led(any());
        verify(tabs, never()).ledInto(any(), any(), any());
    }


    @Test
    @DisplayName("값을 꺼낸 뒤 보내기 직전에 사람이 가져갔거나, 가져갔다 이미 돌려줬으면 보내지 않고 꺼낸 값을 지운다")
    void doesNotSendWhenHumanTookBrowserBeforeSending() {
        elements = paymentElements();
        var sends = countSends(() -> {
        });
        for (Runnable taking : List.<Runnable>of(this::takeOver,
            () -> when(tabs.screenSince(browser(OWNER))).thenReturn(Optional.of(SINCE.plusSeconds(5))))) {
            when(owners.human(OWNER)).thenReturn(false);
            when(tabs.screenSince(browser(OWNER))).thenReturn(Optional.of(SINCE));
            byte[] phone = PHONE.getBytes(StandardCharsets.UTF_8);

            assertThat(screens.requestPayment(browser(OWNER), TAB, String.valueOf(origin), SINCE, paymentRequest(), List.of(), agreed::addAll, () -> {
                taking.run();
                return Optional.of(new SimpleAuthValues(Map.of("phone", phone, "birth", "900101".getBytes(StandardCharsets.UTF_8))));
            })).isEqualTo(PaymentIdentityOutcome.TAKEN);
            assertThat(phone).containsOnly((byte)0);
        }
        assertThat(sends).isEmpty();
    }


    @Test
    @DisplayName("보낸 뒤 사람이 가져가면 그 요청의 번호로 멈춤을 보내고, 서비스가 눌렀다고 답해도 요청됐는지 모르는 것으로 본다")
    void stopsAndIsUnsureWhenHumanTakesBrowserWhileSending() {
        elements = paymentElements();
        var sends = countSends(this::takeOver);

        assertThat(screens.requestPayment(browser(OWNER), TAB, String.valueOf(origin), SINCE, paymentRequest(), List.of(), agreed::addAll, SimpleAuthScreensTest::paymentValues))
            .isEqualTo(PaymentIdentityOutcome.UNSURE);
        assertThat(sends).singleElement().satisfies(actId -> verify(screenLink).stop(any(), eq(actId)));
    }


    private static List<LoginScreenDigest.Element> paymentElements() {
        return List.of(input(0, "tel", "휴대폰 번호", 0), input(1, "text", "생년월일", 0), button(2, "결제 요청"));
    }


    /** 결제 창에 보낸 요청마다 그 번호를 모은다. 서비스는 눌렀다고 답한다. */
    private List<String> countSends(Runnable whileSending) {
        var sends = new ArrayList<String>();
        service.handler = (action, request) -> {
            if (action != BrowserLoginLink.Action.AUTH) {
                return answer(action, request);
            }
            sends.add(String.valueOf(request.get("actId")));
            whileSending.run();
            return Map.of("submitted", true);
        };
        return sends;
    }
}
