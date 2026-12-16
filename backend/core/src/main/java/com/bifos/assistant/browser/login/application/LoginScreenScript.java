package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.domain.LoginSites;

import com.bifos.assistant.browser.login.domain.LoginScreenDigest;

import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.domain.CdpConnection;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletionException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 로그인 탭에서 돌릴 화면 요약 식({@code browser/login-screen.js})과 그 답의 해석이다. 답은 페이지가 만든 값이라 정한 칸만, 정한 길이까지만
 * 옮긴다(docs/features/browser/in-chat-login/design.md 의 「PR8 화면 요약」).
 *
 * <p>같은 등록 도메인의 끼워진 화면도 여기서 다룬다(설계 「PR9 같은 등록 도메인의 끼워진 화면」). 고르는 것은 페이지가 꾸미지 못하는 CDP 의 frame 트리
 * 주소다. 최상위가 {@code https} 이고, 그 화면과 부모 화면이 모두 {@code https} 이며 최상위와 등록 도메인이 같고, 틀 요소가 부모 화면에서 보이는
 * 화면만 그 화면의 격리된 실행 공간에서 요약을 읽는다. 다른 등록 도메인 화면과 그 아래 화면은 실행 공간을 만들지 않는다. 누를 좌표는 틀 요소의
 * 내용 상자를 더해 최상위 화면 좌표로 바꾸고, 조상 화면마다 그 좌표의 맨 위 요소가 다음 화면의 틀 요소일 때만 쓴다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class LoginScreenScript {

    /** 창 글 30개와 나머지 글 150개다(login-screen.js 의 상한). */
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
    /** 안을 볼지 CDP 로 확인하는 끼워진 화면 수의 상한이다. 숨은 화면도 센다. 같은 사이트의 숨은 화면이 많아도 CDP 왕복이 이 수에 묶인다. */
    static final int MAX_VISITS = 20;
    /** 화면 식의 그림 번호 시작이다. 끼워진 화면에서는 이보다 작은 번호의 요소만 받는다. */
    private static final int PICTURES = 100_000;
    private static final String WORLD = "fos-login-form";
    /** 틀 요소가 부모 화면에서 보이는가. 화면 식의 보이는 조건과 같다. */
    private static final String OWNER_SHOWN = "function() { const box = this.getBoundingClientRect(); const style = getComputedStyle(this);"
        + " return box.width > 0 && box.height > 0 && style.visibility !== \"hidden\" && style.display !== \"none\""
        + " && !this.closest(\"[aria-hidden=true]\"); }";
    /** 그 좌표의 맨 위 요소가 이 틀 요소이고, 틀 요소가 늘이거나 줄여 그려지지 않았는가. 배율이 있으면 화면 안 좌표를 더한 점이 어긋난다. */
    private static final String OWNER_AT = "function(x, y) { const box = this.getBoundingClientRect();"
        + " return Math.abs(box.width - this.offsetWidth) <= 1 && Math.abs(box.height - this.offsetHeight) <= 1"
        + " && document.elementFromPoint(x, y) === this; }";
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String TEMPLATE = load();


    private static String load() {
        try (InputStream in = LoginScreenScript.class.getResourceAsStream("/browser/login-screen.js")) {
            if (in == null) {
                throw new IllegalStateException("login screen script is missing");
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new UncheckedIOException(ex);
        }
    }


    private static String command(Map<String, Object> command) {
        return TEMPLATE.replace("__COMMAND__", JSON.writeValueAsString(command));
    }


    /** 판단 호출에 보일 화면 요약을 만드는 식이다(설계 「PR8 화면 요약」). */
    static final String DIGEST = command(Map.of("op", "digest"));

    /** 최상위 문서에 넣은 표시({@code data-fos-login})를 남기는 식이다. 끼워진 화면 칸에 넣기 전에 최상위에서 돌린다. */
    static final String MARK = command(Map.of("op", "mark"));


    /**
     * 조작 도구가 노리는 요소를 꼭 담는 화면 요약 식이다. {@code refs} 는 읽기 식의 요소 번호({@code e<N>})이고, 비었으면 {@link #DIGEST} 와 같다(설계
     * 「PR9 비서 도구 거절」).
     */
    static String digest(List<String> refs) {
        return refs.isEmpty() ? DIGEST : command(Map.of("op", "digest", "refs", List.copyOf(refs)));
    }


    /** 간편인증 요청의 요소와 같은 범위에 있는 입력 칸 번호도 함께 읽는다. */
    static String authDigest(List<String> refs, List<String> authRefs) {
        return command(Map.of("op", "digest", "refs", refs, "authRefs", authRefs));
    }


    /** 같은 문서의 같은 번호와 서명인 요소를 화면 안으로 옮기고, 그 가운데가 맨 위 요소일 때 좌표를 돌려주는 식이다. */
    static String locate(double origin, LoginScreenDigest.Element element) {
        return command(at("locate", origin, element));
    }


    /** 같은 문서의 같은 번호와 서명인 입력 칸에 넣은 표시를 남기고 초점을 주는 식이다. */
    static String focus(double origin, LoginScreenDigest.Element element) {
        return command(at("focus", origin, element));
    }


    /** 같은 문서의 같은 번호와 서명인 그림 요소를 화면 안으로 옮기고 문서 기준 좌표와 크기를 돌려주는 식이다. */
    static String box(double origin, LoginScreenDigest.Element element) {
        return command(at("box", origin, element));
    }


    /**
     * 요소 하나를 다루는 명령이다. 이름표가 없어 type, name, id 로만 구분되는 칸도 번호가 밀리면 다른 칸으로 알아보게 서명의 칸을 모두 담는다. 번호는 그
     * 요소가 든 문서 안의 번호다.
     */
    private static Map<String, Object> at(String op, double origin, LoginScreenDigest.Element element) {
        return Map.of("op", op, "origin", origin, "n", element.localN(), "tag", element.tag(), "label", element.label(), "type", element.type(), "name",
            element.name(), "id", element.id(), "autocomplete", element.autocomplete());
    }


    /**
     * 같은 문서의 같은 번호와 서명인 유지 선택의 켜짐과 동의 낱말 확인 재료를 읽고, 꺼져 있으면 누를 좌표를 돌려주는 식이다(login-keep 설계 「화면 요약」).
     * {@code dialog} 면 유지 질문 단추라 가장 가까운 대화 상자의 글도 읽는다.
     */
    static String keep(double origin, LoginScreenDigest.Element element, boolean dialog) {
        Map<String, Object> command = new LinkedHashMap<>(at("keep", origin, element));
        command.put("dialog", dialog);
        return command(command);
    }


    /** 같은 문서의 같은 번호와 서명인 유지 선택에 서버가 켰다는 표시({@code data-fos-keep})를 남기는 식이다. 원격 화면의 제출 감지가 그 요소의 켜짐을 읽는다. */
    static String markKeep(double origin, LoginScreenDigest.Element element) {
        return command(at("markKeep", origin, element));
    }


    /**
     * 유지 선택 읽기 식의 답이다. {@code ok} 이고 {@code checked} 면 이미 켜져 있고, {@code ok} 이고 켜져 있지 않으면 {@code x}, {@code y} 가 누를
     * 좌표다. {@code consent} 는 동의 낱말 확인에만 쓰는 그 요소의 글이고 로그, 모델, 진행 기록에 남기지 않는다. {@link #toString()} 은 그 글을 내지 않는다.
     */
    record Kept(boolean ok, boolean checked, double x, double y, String consent) {


        static final Kept MISSING = new Kept(false, false, 0, 0, "");

        @Override
        public String toString() {
            return "Kept[ok=" + ok + ", checked=" + checked + ", 글 숨김]";
        }
    }


    /** 유지 선택 읽기 식의 답을 읽는다. {@code top} 이 거짓이면 끼워진 화면의 답이어야 한다. 좌표는 그 문서 안 좌표다. */
    static Kept kept(JsonNode result, boolean top) {
        JsonNode value = LoginFormScript.value(result);
        boolean ok = value.path("top").asBoolean(!top) == top && value.path("ok").asBoolean(false);
        boolean checked = value.path("checked").asBoolean(false);
        boolean placed = checked || value.path("x").isNumber() && value.path("y").isNumber();
        return new Kept(ok && placed, checked, value.path("x").asDouble(), value.path("y").asDouble(), cut(value.path("consent").asString(""), 4_000));
    }


    /**
     * 그 문서 유지 선택의 켜짐을 읽는다. 끼워진 화면이면 좌표를 최상위 화면 좌표로 바꾸고, 조상 화면이 덮었으면 {@code ok} 가 아니다. 화면 요약이 같은 등록
     * 도메인의 끼워진 화면만 담으므로 다른 등록 도메인 화면의 요소는 여기 오지 않는다.
     */
    static Kept keep(CdpConnection connection, LoginScreenDigest.Doc doc, LoginScreenDigest.Element element, boolean dialog) {
        long context = context(connection, doc);
        Kept local = kept(BrowserLoginDriver.evaluate(connection, context, keep(doc.timeOrigin(), element, dialog)), doc.top());
        if (!local.ok() || local.checked() || doc.top()) {
            return local;
        }
        try {
            Located top = toTop(connection, doc.frameId(), local.x(), local.y());
            return top.ok() ? new Kept(true, false, top.x(), top.y(), local.consent()) : Kept.MISSING;
        } catch (CompletionException | IllegalStateException ex) {
            return Kept.MISSING;
        }
    }


    /** 그 문서의 유지 선택에 켰다는 표시를 남긴다. 남기지 못하면 거짓이다. */
    static boolean markKeep(CdpConnection connection, LoginScreenDigest.Doc doc, LoginScreenDigest.Element element) {
        JsonNode value = LoginFormScript.value(BrowserLoginDriver.evaluate(connection, context(connection, doc), markKeep(doc.timeOrigin(), element)));
        return value.path("top").asBoolean(!doc.top()) == doc.top() && value.path("ok").asBoolean(false);
    }


    /** 같은 문서의 같은 번호와 서명인 고를 칸(select)에서 글이 {@code option} 인 선택지를 고르는 식이다. 간편인증 카드가 쓴다. */
    static String choose(double origin, LoginScreenDigest.Element element, String option) {
        Map<String, Object> command = new LinkedHashMap<>(at("choose", origin, element));
        command.put("option", option);
        return command(command);
    }


    /** 그 번호의 고를 칸마다 보이는 선택지 글을 읽는 식이다. */
    static String options(Collection<Integer> ns) {
        return command(Map.of("op", "options", "ns", List.copyOf(ns)));
    }


    /** 선택지 읽기 식의 답이다. 고를 칸의 요약 번호마다 선택지 글이고, 글은 40자까지 받는다. */
    static Map<Integer, List<String>> options(JsonNode result) {
        Map<Integer, List<String>> options = new LinkedHashMap<>();
        for (Map.Entry<String, JsonNode> entry : LoginFormScript.value(result).path("options").properties()) {
            List<String> read = new ArrayList<>();
            entry.getValue().forEach(text -> read.add(cut(text.asString(""), 40)));
            options.put(Integer.valueOf(entry.getKey()), List.copyOf(read));
        }
        return options;
    }


    /** 화면 요약 식의 답에서 읽기 식의 요소 번호({@code e<N>})가 가리킨 요약 요소 번호를 읽는다. 요약 요소가 아닌 번호는 뺀다. */
    static Map<String, Integer> refs(JsonNode result) {
        Map<String, Integer> refs = new LinkedHashMap<>();
        for (JsonNode row : LoginFormScript.value(result).path("refs")) {
            if (row.path("ref").isString() && row.path("n").isInt() && row.path("n").asInt() >= 0) {
                refs.put(row.path("ref").asString(), row.path("n").asInt());
            }
        }
        return refs;
    }


    /** 그 번호의 입력 칸을 비우는 식이다. */
    static String clear(Collection<Integer> ns) {
        return command(Map.of("op", "clear", "ns", List.copyOf(ns)));
    }


    /**
     * 화면 요약 식의 답을 읽는다. 글과 요소는 정한 개수와 길이까지만 옮기고, 모양이 맞지 않는 줄은 버린다.
     *
     * @throws IllegalStateException 식이 예외로 끝났거나, 최상위 문서가 아니거나, 답의 모양이 다르다. 메시지에 페이지 글을 넣지 않는다
     */
    static LoginScreenDigest digest(JsonNode result) {
        return parse(result, true);
    }


    /** {@code top} 이면 최상위 문서의 답만, 아니면 끼워진 화면의 답만 받는다. */
    private static LoginScreenDigest parse(JsonNode result, boolean top) {
        return parseValue(LoginFormScript.value(result), top);
    }


    /** 요약 식이 돌려준 값을 읽는다. 브라우저 서비스의 {@code login.read} 가 돌려준 문서별 {@code screen} 도 같은 모양이다. */
    static LoginScreenDigest parseValue(JsonNode value, boolean top) {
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
                    cut(row.path("href").asString(""), 253), row.path("disabled").asBoolean(false)));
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


    /** 요소 다루기 식의 답이다. {@code ok} 이면 {@code x}, {@code y} 가 누를 좌표다. */
    record Located(boolean ok, double x, double y) {
    }


    /** 요소 다루기 식의 답을 읽는다. 좌표가 없으면 {@code ok} 가 아니다. */
    static Located located(JsonNode result) {
        return located(result, true);
    }


    /** {@code top} 이 거짓이면 끼워진 화면의 답이어야 한다. 좌표는 그 화면 안 좌표다. */
    static Located located(JsonNode result, boolean top) {
        JsonNode value = LoginFormScript.value(result);
        boolean ok = value.path("top").asBoolean(!top) == top && value.path("ok").asBoolean(false);
        return new Located(ok && value.path("x").isNumber() && value.path("y").isNumber(), value.path("x").asDouble(), value.path("y").asDouble());
    }


    /** 그림 요소의 문서 기준 좌표와 크기, 화면 크기다. 그림이 아니거나 문서가 바뀌었으면 {@code ok} 가 아니다. */
    record Box(boolean ok, double x, double y, double width, double height, double viewWidth, double viewHeight) {

        /** 화면 넓이의 절반보다 작은 그림인가. 크면 그림이 아닌 화면 전체를 보낼 수 있어 자르지 않는다(설계 DECISION52). */
        boolean small() {
            return ok && width > 0 && height > 0 && width * height < viewWidth * viewHeight / 2;
        }
    }


    /** 그림 위치 식의 답을 읽는다. */
    static Box box(JsonNode result) {
        JsonNode value = LoginFormScript.value(result);
        boolean ok = value.path("top").asBoolean(false) && value.path("ok").asBoolean(false) && value.path("width").isNumber();
        return new Box(ok, value.path("x").asDouble(), value.path("y").asDouble(), value.path("width").asDouble(), value.path("height").asDouble(),
            value.path("viewWidth").asDouble(), value.path("viewHeight").asDouble());
    }


    /** 초점 주기와 비우기 식의 답이 성공인가. */
    static boolean ok(JsonNode result) {
        JsonNode value = LoginFormScript.value(result);
        return value.path("top").asBoolean(false) && value.path("ok").asBoolean(false);
    }


    /**
     * 최상위 문서와 같은 등록 도메인의 보이는 끼워진 화면을 읽은 화면 요약이다. 최상위는 {@code expression} 으로, 끼워진 화면은 {@link #DIGEST} 로
     * 읽고 그 화면의 요소와 글 덩어리에 화면 번호를 붙여 더한다. 끼워진 화면 하나를 읽지 못하면 그 화면과 그 아래만 뺀다.
     *
     * @param skip 안을 읽지 않을 끼워진 화면 주소. 공개 웹 주소가 아닌 곳이다
     * @throws IllegalStateException 최상위 문서를 읽지 못했다
     */
    static LoginScreenDigest read(CdpConnection connection, String expression, Predicate<String> skip) {
        JsonNode tree = connection.send("Page.getFrameTree", Map.of()).join().path("frameTree");
        long top = world(connection, tree.path("frame").path("id").asString(""));
        LoginScreenDigest digest = digest(BrowserLoginDriver.evaluate(connection, top, expression));
        Optional<String> site = LoginSites.site(digest.host());
        if (!digest.https() || site.isEmpty()) {
            return digest;
        }
        List<LoginScreenDigest.Inner> inner = new ArrayList<>();
        Walk walk = new Walk(connection, site.get(), skip, inner, new ArrayList<>(digest.texts()), new ArrayList<>(digest.elements()),
            new AtomicInteger());
        walk(walk, tree, top);
        return inner.isEmpty() ? digest
            : new LoginScreenDigest(digest.url(), digest.title(), digest.timeOrigin(), walk.texts(), walk.elements(), digest.frames(), inner);
    }


    /** 끼워진 화면을 따라 내려가며 모으는 값이다. */
    private record Walk(CdpConnection connection, String site, Predicate<String> skip, List<LoginScreenDigest.Inner> inner,
        List<LoginScreenDigest.Text> texts, List<LoginScreenDigest.Element> elements, AtomicInteger visits) {
    }


    private static void walk(Walk walk, JsonNode node, long parentContext) {
        CdpConnection connection = walk.connection();
        List<LoginScreenDigest.Inner> inner = walk.inner();
        for (JsonNode child : node.path("childFrames")) {
            if (inner.size() >= MAX_INNER || walk.visits().get() >= MAX_VISITS) {
                return;
            }
            String frameId = child.path("frame").path("id").asString("");
            String url = child.path("frame").path("url").asString("");
            // 다른 등록 도메인이나 http 화면은 안을 보지 않고, 그 아래 화면도 부모가 다른 등록 도메인이라 보지 않는다. 공개 웹 주소가 아닌 화면도 읽지 않는다
            if (frameId.isEmpty() || !sameSite(url, walk.site()) || walk.skip().test(url)) {
                continue;
            }
            walk.visits().incrementAndGet();
            try {
                if (!ownerShown(connection, frameId, parentContext)) {
                    continue;
                }
                long context = world(connection, frameId);
                LoginScreenDigest read = parse(BrowserLoginDriver.evaluate(connection, context, DIGEST), false);
                // 식이 돈 문서가 트리가 가리킨 화면과 다르면(그 사이 옮겨 감) 쓰지 않는다
                if (!read.https() || !read.host().equals(host(url))) {
                    continue;
                }
                addInner(inner, frameId, read, walk.texts(), walk.elements());
                walk(walk, child, context);
            } catch (CompletionException | IllegalStateException ex) {
                // 읽는 사이 사라진 화면이다. 그 화면과 그 아래는 빼고 이어 간다
            }
        }
    }


    /**
     * 끼워진 화면 하나를 요약에 더한다. 화면 번호는 지금까지 더한 화면 수의 다음이다. CDP 로 읽은 요약과 브라우저 서비스가 읽은 요약이 같은 번호와 같은 요소를
     * 갖게 두 길이 함께 쓴다.
     */
    static void addInner(List<LoginScreenDigest.Inner> inner, String frameId, LoginScreenDigest read, List<LoginScreenDigest.Text> texts,
        List<LoginScreenDigest.Element> elements) {
        int index = inner.size() + 1;
        inner.add(new LoginScreenDigest.Inner(index, frameId, read.url(), read.timeOrigin()));
        // 그림은 자르기가 최상위 좌표만 다뤄 담지 않는다. 많으면 글자 칸, 단추, 링크 차례로 남기고 문서 차례로 둔다
        read.elements().stream().filter(element -> !element.image() && element.n() >= 0 && element.n() < PICTURES)
            .sorted(Comparator.comparingInt(LoginScreenScript::rank)).limit(INNER_ELEMENTS)
            .sorted(Comparator.comparingInt(LoginScreenDigest.Element::n)).map(element -> element.in(index)).forEach(elements::add);
        // 끼워진 화면 안의 틀림 글과 안내도 판단이 보게 글 덩어리를 더한다. 번호는 요약 전체의 차례다
        read.texts().stream().limit(INNER_TEXTS).forEach(text -> texts.add(text.in(index,
            texts.stream().mapToInt(LoginScreenDigest.Text::n).max().orElse(-1) + 1)));
    }


    /** 그 주소가 {@code https} 이고 등록 도메인이 {@code site} 인가. */
    static boolean sameSite(String url, String site) {
        return BrowserLoginDriver.https(url) && LoginSites.site(host(url)).filter(site::equals).isPresent();
    }


    private static String host(String url) {
        return WebHosts.host(url).toLowerCase(Locale.ROOT).replaceAll("\\.+$", "");
    }


    private static int rank(LoginScreenDigest.Element element) {
        if (List.of("input", "select", "textarea").contains(element.tag()) || element.checkbox()) {
            return 0;
        }
        return element.button() ? 1 : element.link() ? 2 : 3;
    }


    /** 그 화면의 격리된 실행 공간이다. */
    private static long world(CdpConnection connection, String frameId) {
        long context = frameId.isEmpty() ? 0
            : connection.send("Page.createIsolatedWorld", Map.of("frameId", frameId, "worldName", WORLD)).join().path("executionContextId").asLong(0);
        if (context == 0) {
            throw new IllegalStateException("login screen context missing");
        }
        return context;
    }


    /** 요소가 든 문서의 격리된 실행 공간이다. */
    static long context(CdpConnection connection, LoginScreenDigest.Doc doc) {
        return doc.top() ? BrowserLoginDriver.isolatedContext(connection) : world(connection, doc.frameId());
    }


    private static Optional<String> owner(CdpConnection connection, String frameId, long parentContext) {
        long node = connection.send("DOM.getFrameOwner", Map.of("frameId", frameId)).join().path("backendNodeId").asLong(0);
        if (node == 0) {
            return Optional.empty();
        }
        String object = connection.send("DOM.resolveNode", Map.of("backendNodeId", node, "executionContextId", parentContext)).join()
            .path("object").path("objectId").asString("");
        return object.isEmpty() ? Optional.empty() : Optional.of(object);
    }


    private static boolean ownerShown(CdpConnection connection, String frameId, long parentContext) {
        return owner(connection, frameId, parentContext).map(object -> call(connection, object, OWNER_SHOWN, List.of())).orElse(false);
    }


    private static boolean call(CdpConnection connection, String object, String function, List<Object> args) {
        JsonNode answer = connection.send("Runtime.callFunctionOn", Map.of("objectId", object, "functionDeclaration", function, "arguments",
            args.stream().map(arg -> Map.of("value", arg)).toList(), "returnByValue", true)).join();
        return !answer.has("exceptionDetails") && answer.path("result").path("value").asBoolean(false);
    }


    /**
     * 그 문서 요소의 누를 최상위 좌표다. 끼워진 화면이면 그 화면 안 좌표에 틀 요소의 내용 상자를 더하고, 최상위부터 조상 화면마다 그 좌표의 맨 위 요소가 다음
     * 화면의 틀 요소일 때만 좌표를 돌려준다. 다른 화면이 덮거나 화면이 사라졌으면 {@code ok} 가 아니다.
     */
    static Located locate(CdpConnection connection, LoginScreenDigest.Doc doc, LoginScreenDigest.Element element) {
        long context = context(connection, doc);
        Located local = located(BrowserLoginDriver.evaluate(connection, context, locate(doc.timeOrigin(), element)), doc.top());
        if (!local.ok() || doc.top()) {
            return local;
        }
        try {
            return toTop(connection, doc.frameId(), local.x(), local.y());
        } catch (CompletionException | IllegalStateException ex) {
            return new Located(false, 0, 0);
        }
    }


    private static Located toTop(CdpConnection connection, String frameId, double x, double y) {
        List<String> chain = chain(connection.send("Page.getFrameTree", Map.of()).join().path("frameTree"), frameId);
        if (chain.size() < 2) {
            return new Located(false, 0, 0);
        }
        double[] origin = contentOrigin(connection, frameId);
        double topX = origin[0] + x;
        double topY = origin[1] + y;
        for (int i = 0; i < chain.size() - 1; i++) {
            double[] at = i == 0 ? new double[] {0, 0} : contentOrigin(connection, chain.get(i));
            long context = world(connection, chain.get(i));
            Optional<String> owner = owner(connection, chain.get(i + 1), context);
            if (owner.isEmpty() || !call(connection, owner.get(), OWNER_AT, List.of(topX - at[0], topY - at[1]))) {
                return new Located(false, 0, 0);
            }
        }
        return new Located(true, topX, topY);
    }


    /** 그 화면 틀 요소 내용 상자의 왼쪽 위다. 최상위 화면 좌표이고 중첩된 화면도 더해져 있다(2026-12-08 실제 Chromium 으로 확인). */
    private static double[] contentOrigin(CdpConnection connection, String frameId) {
        long node = connection.send("DOM.getFrameOwner", Map.of("frameId", frameId)).join().path("backendNodeId").asLong(0);
        JsonNode content = connection.send("DOM.getBoxModel", Map.of("backendNodeId", node)).join().path("model").path("content");
        if (node == 0 || !content.path(0).isNumber() || !content.path(1).isNumber()) {
            throw new IllegalStateException("login frame box missing");
        }
        return new double[] {content.path(0).asDouble(), content.path(1).asDouble()};
    }


    /** 최상위부터 그 화면까지의 frame 번호다. 트리에 없으면 빈 목록이다. */
    private static List<String> chain(JsonNode node, String frameId) {
        String id = node.path("frame").path("id").asString("");
        if (id.equals(frameId)) {
            return List.of(id);
        }
        for (JsonNode child : node.path("childFrames")) {
            List<String> below = chain(child, frameId);
            if (!below.isEmpty()) {
                List<String> found = new ArrayList<>();
                found.add(id);
                found.addAll(below);
                return found;
            }
        }
        return List.of();
    }


    /**
     * 그 문서의 입력 칸에 초점을 준다. 끼워진 화면이면 그 문서가 초점을 쥐었는지도 본다. 다른 화면이 초점을 쥔 채 글자를 보내면 그 화면 칸에 들어가기
     * 때문이다(2026-12-08 실제 Chromium 에서 끼워진 화면의 {@code focus()} 뒤 {@code document.hasFocus()} 가 참인 것을 확인).
     */
    static boolean focus(CdpConnection connection, long context, LoginScreenDigest.Doc doc, LoginScreenDigest.Element element) {
        return focusMiss(connection, context, doc, element).isEmpty();
    }


    /**
     * {@link #focus} 와 같고, 초점을 주지 못했으면 그 까닭의 종류를 돌려준다. 종류는 화면 식이 갈린 확인 이름(문서 바뀜, 태그, 이름, 속성 이름, 숨음, 읽기 전용,
     * 초점이 간 요소의 태그)이고 값과 글은 없다. 주었으면 빈 값이다.
     */
    static Optional<String> focusMiss(CdpConnection connection, long context, LoginScreenDigest.Doc doc, LoginScreenDigest.Element element) {
        JsonNode value = LoginFormScript.value(BrowserLoginDriver.evaluate(connection, context, focus(doc.timeOrigin(), element)));
        if (value.path("top").asBoolean(!doc.top()) != doc.top()) {
            return Optional.of("frame");
        }
        if (!value.path("ok").asBoolean(false)) {
            String why = value.path("why").asString("");
            return Optional.of(why.isEmpty() ? "unknown" : why.replaceAll("[^a-z_-]", ""));
        }
        return doc.top() || value.path("focused").asBoolean(false) ? Optional.empty() : Optional.of("frame_focus");
    }


    /** 요소들을 든 문서마다 비운다. 비울 문서가 없거나 사라졌으면 건너뛴다. */
    static void clear(CdpConnection connection, LoginScreenDigest digest, Collection<LoginScreenDigest.Element> elements) {
        Map<Optional<LoginScreenDigest.Doc>, List<Integer>> byDoc = elements.stream().collect(Collectors.groupingBy(digest::docOf,
            LinkedHashMap::new, Collectors.mapping(LoginScreenDigest.Element::localN, Collectors.toList())));
        byDoc.forEach((doc, ns) -> doc.ifPresent(found -> {
            try {
                BrowserLoginDriver.evaluate(connection, context(connection, found), clear(ns));
            } catch (CompletionException | IllegalStateException ex) {
                // 문서가 바뀌었으면 비울 칸도 없다
            }
        }));
    }


    private static String cut(String text, int length) {
        String trimmed = text.strip();
        return trimmed.length() <= length ? trimmed : trimmed.substring(0, length);
    }
}
