package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserLoginLink.Action;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.application.dto.LoginElementPick;
import com.bifos.assistant.browser.login.application.dto.LoginServiceScreen;
import com.bifos.assistant.browser.login.application.dto.LoginTopRead;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

/**
 * 로그인 흐름과 작업 탭 판정이 브라우저 서비스로 화면을 읽는 길이다(docs/features/browser/browser-service/design.md 의 「6단계 로그인
 * 값 넣기」). 판정 식과 화면 요약은 서비스의 {@code login.read} 한 번으로 받고 지금의 {@link LoginForm}, {@link LoginScreenDigest} 모양으로 옮긴다.
 *
 * <p>최상위 호스트를 모르면 판정만 먼저 읽고, 그 호스트의 등록 도메인을 붙여 같은 등록 도메인의 끼워진 화면까지 읽는다. 끼워진 화면을 고르는 상한과 차례는
 * CDP 로 읽던 때와 같다({@link #addInner}). 값 넣기와 누르기는 읽을 때 서비스가 준 문서 번호와 요소 서명을 쓴다.
 * 화면 글과 주소는 실패 사유와 로그에 넣지 않는다.
 */
@Component
@RequiredArgsConstructor
class LoginReads {

    /** 읽기 식의 요소 번호를 함께 보낼 수 있는 상한이다. 서비스가 받는 상한과 같다. */
    static final int MAX_REFS = 32;
    /** 화면 요약의 글 상한이다. 창 글 30개와 나머지 글 150개다(이미지 요약 식의 상한). */
    private static final int MAX_TEXTS = 180;
    private static final int TEXT_LENGTH = 200;
    /** 요소 200개와 그림 20개다. */
    private static final int MAX_ELEMENTS = 220;
    private static final int ELEMENT_LABEL = 80;
    private static final int MAX_FRAMES = 10;
    /** 요소를 더하는 끼워진 화면 수와 화면마다의 요소 수 상한이다. */
    static final int MAX_INNER = 5;
    static final int INNER_ELEMENTS = 60;
    static final int INNER_TEXTS = 40;
    /** 요약 식의 그림 번호 시작이다. 끼워진 화면에서는 이보다 작은 번호의 요소만 받는다. */
    private static final int PICTURES = 100_000;
    /** 한 화면에서 받는 칸 수 상한이다. 넘으면 칸을 하나도 받지 않아 로그인 화면으로 보지 않는다. 화면 요약은 그대로 읽는다. */
    static final int MAX_FIELDS = 40;
    private static final Set<String> KINDS = Set.of("username", "password", "code", "text");

    private final BrowserTabControl tabs;
    private final BrowserUsage usage;
    private final BrowserLoginHold loginHold;
    private final BrowserLoginLink service;
    private final BrowserScreenLink screens;


    /**
     * 켜진 브라우저의 서비스에 일을 맡긴다. 그동안 브라우저를 쓰는 중으로 둔다. 꺼졌으면 빈 값이고, 일이 실패하면 던진다.
     *
     * @throws IllegalStateException 서비스가 거절했거나 닿지 못했다
     */
    <T> Optional<T> with(BrowserKey browserKey, Function<Target, T> work) {
        Optional<RunningBrowser> running = tabs.running(browserKey);
        if (running.isEmpty()) {
            return Optional.empty();
        }
        try (BrowserUsageHandle ignored = usage.open(running.get().browser().id())) {
            return Optional.ofNullable(work.apply(running.get().target()));
        }
    }


    /**
     * 그 탭의 용도다. 로그인 잠금이 지키는 탭(전용 로그인 창과 그 창이 연 팝업)은 {@code login}, 나머지는 작업 탭 {@code work} 다. 로그인 흐름이 아닌 호출자는 작업
     * 탭만 읽는다. 서비스도 전용 창인지와 용도가 다르면 거절한다.
     */
    String purpose(BrowserKey browserKey, String tab, String caller) {
        return BrowserScreenLink.LOGIN.equals(caller) && loginHold.guarded(browserKey).contains(tab) ? "login" : "work";
    }


    /** 최상위 판정만 읽는다. http 이거나 공개 웹 주소가 아닌 화면은 서비스가 거절해 던진다. */
    LoginTopRead top(Target target, String tab, String purpose, String caller) {
        return top(service.call(target, Action.READ, caller, Map.of("tabId", tab, "purpose", purpose)));
    }


    /** 판정과 같은 등록 도메인의 끼워진 화면까지 담은 화면 요약을 읽는다. 읽는 사이 최상위 호스트가 바뀌면 서비스가 거절해 던진다. */
    LoginScreenDigest screen(Target target, String tab, String purpose, List<String> refs, String caller) {
        return read(target, tab, purpose, refs, caller).digest();
    }


    /** {@link #screen} 과 같고, 넣기와 누르기 요청에 붙일 문서 목록과 요소 값을 함께 돌려준다. */
    LoginServiceScreen read(Target target, String tab, String purpose, List<String> refs, String caller) {
        return readAt(target, tab, purpose, top(target, tab, purpose, caller).host(), refs, List.of(), caller);
    }


    /**
     * 최상위 호스트를 아는 화면을 읽는다. 간편인증 창({@code auth})은 판정만 먼저 읽을 수 없어 이 길로 읽는다. {@code authRefs} 를 주면 서비스가 간편인증
     * 범위를 함께 정하고, 최상위와 출처가 같은 문서만 읽는다.
     */
    LoginServiceScreen readAt(Target target, String tab, String purpose, String host, List<String> refs, List<String> authRefs, String caller) {
        Map<String, Object> request = new HashMap<>(Map.of("tabId", tab, "purpose", purpose, "site", site(host), "host", host));
        if (!refs.isEmpty()) {
            request.put("refs", refs.stream().distinct().limit(MAX_REFS).toList());
        }
        if (!authRefs.isEmpty()) {
            request.put("authRefs", authRefs.stream().distinct().limit(MAX_REFS).toList());
        }
        return screen(service.call(target, Action.READ, caller, request));
    }


    /**
     * 그 탭의 지금 주소다. 서비스가 화면 읽기를 거절한 탭(http, 공개 웹이 아닌 주소)이 어떤 주소인지 판정할 때만 쓴다. 화면 글은 받지 않는다. 탭이 없으면 빈 값이다.
     *
     * @throws IllegalStateException 서비스가 거절했거나 닿지 못했다
     */
    Optional<String> tabUrl(Target target, String tab) {
        return switch (screens.tabs(target)) {
            case BrowserScreenLink.Done<BrowserScreenLink.Tabs> done -> done.value().tabs().stream().filter(each -> each.id().equals(tab))
                .map(BrowserScreenLink.Tab::url).findFirst();
            case BrowserScreenLink.Refused<BrowserScreenLink.Tabs> refused -> throw new IllegalStateException("browser service refused code=" + refused.code());
            case BrowserScreenLink.Unreachable<BrowserScreenLink.Tabs> unreachable -> throw new IllegalStateException("browser service unreachable");
        };
    }


    /**
     * 화면 읽기가 정한 결제 화면인가. 화면 읽기는 지금 탭 하나만 읽으므로, 답이 그 탭의 것이 아니거나 거절됐거나 표시가 없으면 빈 값이다. 탭을 지정해 읽으면 구매를 맡긴
     * 탭으로 보아 결제 화면으로 치지 않으므로 지정하지 않는다. 화면 글은 쓰지 않는다.
     */
    Optional<Boolean> paymentScreen(Target target, String tab) {
        return screens.read(target, new BrowserScreenLink.Rules(List.of(), Set.of(), Set.of())) instanceof BrowserScreenLink.Done<BrowserScreenLink.Screen> done
            && tab.equals(done.value().tabId()) && done.value().page() != null && done.value().page().path("payment_screen").isBoolean()
                ? Optional.of(done.value().page().path("payment_screen").booleanValue()) : Optional.empty();
    }


    /**
     * 서비스가 아는 탭 번호 전부다. 다시 뜬 뒤 남은 로그인 창을 찾을 때만 쓴다.
     *
     * @throws IllegalStateException 서비스가 거절했거나 닿지 못했다
     */
    List<String> tabIds(Target target) {
        return switch (screens.tabs(target)) {
            case BrowserScreenLink.Done<BrowserScreenLink.Tabs> done -> done.value().tabs().stream().map(BrowserScreenLink.Tab::id).toList();
            case BrowserScreenLink.Refused<BrowserScreenLink.Tabs> refused -> throw new IllegalStateException("browser service refused code=" + refused.code());
            case BrowserScreenLink.Unreachable<BrowserScreenLink.Tabs> unreachable -> throw new IllegalStateException("browser service unreachable");
        };
    }


    /** 서비스의 읽기 결과에서 최상위 판정과 탭 주소를 꺼낸다. */
    static LoginTopRead top(JsonNode result) {
        JsonNode frames = result.path("frames");
        JsonNode documents = result.path("documents");
        if (!frames.isArray() || frames.isEmpty() || !documents.isArray() || documents.isEmpty() || !documents.get(0).path("url").isString()) {
            throw new IllegalStateException("login read answered an unexpected shape");
        }
        return new LoginTopRead(formValue(frames.get(0).path("form")), documents.get(0).path("url").asString());
    }


    /**
     * 서비스의 읽기 결과를 화면 요약으로 옮긴다. 첫 문서가 최상위이고 나머지는 같은 등록 도메인의 끼워진 화면을 문서 차례(깊이 우선)로 담았다. CDP 로 읽던 때처럼
     * 끼워진 화면은 {@link #MAX_INNER} 개까지 더하고, 모양이 다른 화면은 뺀다.
     */
    static LoginScreenDigest digest(JsonNode result) {
        return screen(result).digest();
    }


    /** {@link #digest} 와 같고, 요약의 요소 번호마다 서비스가 다시 찾을 문서와 요소 값을 함께 옮긴다. */
    static LoginServiceScreen screen(JsonNode result) {
        JsonNode frames = result.path("frames");
        if (!frames.isArray() || frames.isEmpty()) {
            throw new IllegalStateException("login read answered an unexpected shape");
        }
        LoginScreenDigest top = screenValue(frames.get(0).path("screen"), true);
        Map<Integer, LoginElementPick> picks = new HashMap<>();
        picks(frames.get(0), 0, picks);
        Map<String, Integer> basics = new HashMap<>();
        Map<String, Integer> refs = new HashMap<>();
        Set<Integer> authFields = new HashSet<>();
        Map<Integer, List<String>> options = new HashMap<>();
        extras(frames.get(0), 0, refs, authFields, options);
        for (JsonNode row : frames.get(0).path("screen").path("elements")) {
            if (row.path("basic").isString() && row.path("n").isInt()) {
                basics.putIfAbsent(row.path("basic").asString(), row.path("n").asInt());
            }
        }
        List<LoginScreenDigest.Inner> inner = new ArrayList<>();
        List<LoginScreenDigest.Text> texts = new ArrayList<>(top.texts());
        List<LoginScreenDigest.Element> elements = new ArrayList<>(top.elements());
        for (int i = 1; i < frames.size() && inner.size() < MAX_INNER; i++) {
            JsonNode frame = frames.get(i);
            String frameId = frame.path("frameId").asString("");
            LoginScreenDigest read;
            try {
                read = screenValue(frame.path("screen"), false);
            } catch (IllegalStateException ex) {
                continue;
            }
            if (frameId.isEmpty() || !read.https()) {
                continue;
            }
            Set<Integer> wanted = new HashSet<>();
            frame.path("screen").path("refs").forEach(row -> wanted.add(row.path("n").asInt(-1)));
            addInner(inner, frameId, read, texts, elements, wanted);
            picks(frame, inner.size(), picks);
            extras(frame, inner.size(), refs, authFields, options);
        }
        LoginScreenDigest digest = inner.isEmpty() ? top
            : new LoginScreenDigest(top.url(), top.title(), top.timeOrigin(), texts, elements, top.frames(), inner);
        return new LoginServiceScreen(formValue(frames.get(0).path("form")), digest, result.path("documents"), picks, basics, refs, authFields, options);
    }


    /** 그 문서의 읽기 식 요소 번호 대응, 간편인증 범위, 고를 칸의 선택지를 요약 번호로 옮긴다. 읽기 식 번호가 여러 문서에서 맞으면 앞 문서를 쓴다. */
    private static void extras(JsonNode frame, int index, Map<String, Integer> refs, Set<Integer> authFields, Map<Integer, List<String>> options) {
        JsonNode screen = frame.path("screen");
        int base = index * LoginScreenDigest.FRAME_STEP;
        for (JsonNode row : screen.path("refs")) {
            if (row.path("ref").isString() && row.path("n").isInt() && row.path("n").asInt() >= 0) {
                refs.putIfAbsent(row.path("ref").asString(), base + row.path("n").asInt());
            }
        }
        Stream.concat(screen.path("authFields").valueStream(), screen.path("authControls").valueStream()).forEach(n -> {
            if (n.isInt() && n.asInt() >= 0) {
                authFields.add(base + n.asInt());
            }
        });
        for (JsonNode row : screen.path("elements")) {
            if (row.path("n").isInt() && row.path("options").isArray()) {
                List<String> choices = new ArrayList<>();
                row.path("options").forEach(option -> choices.add(option.asString("")));
                options.put(base + row.path("n").asInt(), List.copyOf(choices));
            }
        }
    }


    /** 그 문서의 요소마다 요약 번호({@code index} 번째 끼워진 화면이면 화면 번호를 더한 번호)로 서비스가 다시 찾을 값을 담는다. 값이 모자란 요소는 뺀다. */
    private static void picks(JsonNode frame, int index, Map<Integer, LoginElementPick> picks) {
        String frameId = frame.path("frameId").asString("");
        for (JsonNode row : frame.path("screen").path("elements")) {
            if (row.path("n").isInt() && row.path("signature").isString() && row.path("identity").isString() && !frameId.isEmpty()) {
                int n = row.path("n").asInt();
                picks.put(index * LoginScreenDigest.FRAME_STEP + n, new LoginElementPick(frameId, n, row.path("signature").asString(),
                    row.path("identity").asString()));
            }
        }
    }


    /** 그 호스트의 등록 도메인이다. 공개 접미사 목록에 없는 호스트는 호스트 그대로를 사이트로 본다. 로그인 흐름의 다른 곳과 같다. */
    static String site(String host) {
        return LoginSites.site(host).orElse(host);
    }


    static String host(String url) {
        return WebHosts.host(url).toLowerCase(Locale.ROOT).replaceAll("\\.+$", "");
    }


    /**
     * 판정 식이 돌려준 값을 읽는다. 브라우저 서비스의 {@code login.read} 가 돌려준 문서별 {@code form} 도 같은 모양이다.
     *
     * <p>칸이 {@link #MAX_FIELDS} 개를 넘는 화면(이력서 편집처럼 칸이 많은 양식)은 칸 없이 돌려준다. 던지면 화면 전체를 읽지 못한 것이 되어 비서의 조작이
     * 모두 막힌다.
     *
     * @throws IllegalStateException 최상위 문서가 아니거나 답의 모양이 다르다. 메시지에 페이지 글을 넣지 않는다
     */
    static LoginForm formValue(JsonNode value) {
        if (!value.isObject() || !value.path("top").asBoolean(false) || !value.path("timeOrigin").isNumber()
            || !value.path("fields").isArray()) {
            throw new IllegalStateException("login form script answered an unexpected shape");
        }
        List<LoginForm.Field> fields = new ArrayList<>();
        JsonNode rows = value.path("fields");
        for (JsonNode row : rows.size() > MAX_FIELDS ? List.<JsonNode>of() : rows) {
            String kind = row.path("kind").asString("");
            if (!KINDS.contains(kind) || !row.path("n").isInt()) {
                throw new IllegalStateException("login form script answered an unknown field");
            }
            fields.add(new LoginForm.Field(row.path("n").asInt(), kind, row.path("empty").asBoolean(false), row.path("invalid").asBoolean(false)));
        }
        return new LoginForm(value.path("url").asString(""), value.path("timeOrigin").asDouble(), value.path("newPassword").asBoolean(false), fields);
    }


    /** 요약 식이 돌려준 값을 읽는다. 브라우저 서비스의 {@code login.read} 가 돌려준 문서별 {@code screen} 도 같은 모양이다. */
    static LoginScreenDigest screenValue(JsonNode value, boolean top) {
        if (!value.isObject() || value.path("top").asBoolean(!top) != top || !value.path("timeOrigin").isNumber() || !value.path("url").isString()
            || !value.path("texts").isArray() || !value.path("elements").isArray()) {
            throw new IllegalStateException("login screen script answered an unexpected shape");
        }
        List<LoginScreenDigest.Text> texts = new ArrayList<>();
        for (JsonNode row : value.path("texts")) {
            String text = cut(row.path("text").asString(""), TEXT_LENGTH);
            if (row.path("n").isInt() && !text.isEmpty() && texts.size() < MAX_TEXTS) {
                texts.add(new LoginScreenDigest.Text(row.path("n").asInt(), text, row.path("within").asInt(-1), 0, row.path("dialog").asBoolean(false)));
            }
        }
        List<LoginScreenDigest.Element> elements = new ArrayList<>();
        for (JsonNode row : value.path("elements")) {
            if (row.path("n").isInt() && row.path("tag").isString() && elements.size() < MAX_ELEMENTS) {
                elements.add(new LoginScreenDigest.Element(row.path("n").asInt(), cut(row.path("tag").asString(), 20), cut(row.path("type").asString(""), 20),
                    cut(row.path("role").asString(""), 20), cut(row.path("label").asString(""), ELEMENT_LABEL), cut(row.path("autocomplete").asString(""), 40),
                    cut(row.path("name").asString(""), 40), cut(row.path("id").asString(""), 40), row.path("form").asInt(-1),
                    cut(row.path("href").asString(""), 253), row.path("disabled").asBoolean(false), 0,
                    row.path("pressable").asBoolean(true) ? null : false,
                    row.path("checked").isBoolean() ? row.path("checked").asBoolean() : null, row.path("withheld").asBoolean(false)));
            }
        }
        List<LoginScreenDigest.Frame> frames = new ArrayList<>();
        for (JsonNode row : value.path("frames")) {
            if (row.path("host").isString() && frames.size() < MAX_FRAMES) {
                frames.add(new LoginScreenDigest.Frame(cut(row.path("host").asString(), 253), row.path("width").asInt(0), row.path("height").asInt(0)));
            }
        }
        return new LoginScreenDigest(cut(value.path("url").asString(), 2_000), cut(value.path("title").asString(""), 200),
            value.path("timeOrigin").asDouble(), texts, elements, frames);
    }


    /**
     * 끼워진 화면 하나를 요약에 더한다. 화면 번호는 지금까지 더한 화면 수의 다음이다.
     *
     * @param wanted 조작 도구가 노리는 요소의 그 화면 안 번호. 상한에 밀려 빠지지 않게 먼저 담는다
     */
    static void addInner(List<LoginScreenDigest.Inner> inner, String frameId, LoginScreenDigest read, List<LoginScreenDigest.Text> texts,
        List<LoginScreenDigest.Element> elements, Set<Integer> wanted) {
        int index = inner.size() + 1;
        inner.add(new LoginScreenDigest.Inner(index, frameId, read.url(), read.timeOrigin()));
        // 그림은 자르기가 최상위 좌표만 다뤄 담지 않는다. 많으면 글자 칸, 단추, 링크 차례로 남기고 문서 차례로 둔다
        read.elements().stream().filter(element -> !element.image() && element.n() >= 0 && element.n() < PICTURES)
            .sorted(Comparator.comparingInt(element -> wanted.contains(element.n()) ? -1 : rank(element))).limit(INNER_ELEMENTS)
            .sorted(Comparator.comparingInt(LoginScreenDigest.Element::n)).map(element -> element.in(index)).forEach(elements::add);
        // 끼워진 화면 안의 틀림 글과 안내도 판단이 보게 글 덩어리를 더한다. 번호는 요약 전체의 차례다
        read.texts().stream().limit(INNER_TEXTS).forEach(text -> texts.add(text.in(index,
            texts.stream().mapToInt(LoginScreenDigest.Text::n).max().orElse(-1) + 1)));
    }


    /** 그 주소가 {@code https} 이고 등록 도메인이 {@code site} 인가. */
    static boolean sameSite(String url, String site) {
        return BrowserLoginDriver.https(url) && LoginSites.site(host(url)).filter(site::equals).isPresent();
    }


    private static int rank(LoginScreenDigest.Element element) {
        if (List.of("input", "select", "textarea").contains(element.tag()) || element.checkbox()) {
            return 0;
        }
        return element.button() ? 1 : element.link() ? 2 : 3;
    }


    private static String cut(String text, int length) {
        String trimmed = text.strip();
        return trimmed.length() <= length ? trimmed : trimmed.substring(0, length);
    }
}
