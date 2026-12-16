package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequested;
import com.bifos.assistant.browser.login.domain.type.SimpleAuthWatch;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthEntry;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequest;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthVerdict;
import com.bifos.assistant.browser.login.application.port.SimpleAuthOpeners;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.shared.error.FailureCause;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * 간편인증 카드의 화면 일이다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」).
 *
 * <p>비서가 적은 요소를 멈춘 탭에서 읽어 카드로 받을 수 있는지 판정하고, 로그인 잠금 아래 새로 연 인증 탭에서 같은 서명의 요소를 다시 찾아 앱을 누르고 칸에
 * 넣은 뒤 요청 단추를 누른다. 값은 {@code https} 최상위 문서이고 공개 웹 주소이며 판정 때와 같은 호스트인 화면에만 넣는다. 값, 주소, 화면 글을 로그와 예외에
 * 넣지 않는다. CDP 를 부르므로 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SimpleAuthScreens {

    /** 카드가 글자로 받는 칸의 {@code type} 이다. 비밀번호 칸은 따로 본다. */
    private static final Set<String> TEXT_TYPES = Set.of("", "text", "tel", "number");
    /** 카드가 받지 못하는 보이는 글자 칸의 {@code type} 이다. 이런 칸이 같은 양식에 남으면 원격 화면으로 간다. */
    private static final Set<String> OTHER_TEXT_TYPES = Set.of("", "text", "tel", "number", "email", "password", "search", "url");

    private final BrowserLoginDriver driver;
    private final SimpleAuthOpeners openers;
    /** 누른 뒤 화면이 바뀌기를 기다리는 간격과 상한이다. 테스트가 줄인다. */
    private volatile Duration poll = Duration.ofMillis(300);
    private volatile Duration limit = Duration.ofSeconds(5);


    void timing(Duration pollEvery, Duration upTo) {
        this.poll = pollEvery;
        this.limit = upTo;
    }


    /**
     * 비서가 적은 요소로 카드를 낼 수 있는지 본다. 칸은 글자 칸이나 고를 칸, 앱과 단추는 누를 수 있는 요소여야 하고, 비밀번호 칸은 주민등록번호 뒷자리로만
     * 받는다. 간편인증 범위에 목록에 없는 보이는 글자 칸이 있으면 원격 화면이다.
     */
    public SimpleAuthVerdict judge(Long userId, String tab, SimpleAuthRequest request) {
        return driver.onTab(userId, tab, connection -> judge(connection, request, url -> openers.opener(userId, tab, url)))
            .orElseGet(() -> SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.UNREADABLE, ""));
    }


    /**
     * 비서가 짚은 간편인증 여는 항목을 그 탭에서 읽어 서명과 화면 이름표로 바꾼다(설계 「PR8c 여는 항목 대신 누르기」). 서버가 그 항목을 대신 누른 뒤 인증 탭에서
     * 같은 화면을 다시 만들 때 이 서명으로 찾는다. {@code https} 최상위 공개 웹 화면의 누를 수 있는 요소가 아니면 빈 값이다.
     *
     * @param ref 읽기 도구의 요소 번호
     */
    public Optional<SimpleAuthEntry> entry(Long userId, String tab, String ref) {
        return driver.onTab(userId, tab, connection -> {
            JsonNode raw = BrowserLoginDriver.evaluate(connection, BrowserLoginDriver.isolatedContext(connection), LoginScreenScript.digest(List.of(ref)));
            LoginScreenDigest digest = LoginScreenScript.digest(raw);
            if (!digest.https() || LoginSites.site(digest.host()).isEmpty() || BrowserTabControl.nonPublicAddress(digest.url())) {
                return null;
            }
            return digest.element(LoginScreenScript.refs(raw).get(ref))
                .filter(element -> element.frame() == 0 && !element.disabled() && pressable(element))
                .map(element -> new SimpleAuthEntry(digest.url(), new SimpleAuthPlan.Target(digest.signatures().get(element.n()), element.label())))
                .orElse(null);
        });
    }


    /**
     * @param opener 그 주소의 화면에서 서버가 대신 누른 여는 항목. 있으면 비서가 적은 여는 항목 대신 쓴다. 새로 연 인증 탭은 누르기 전의 화면으로 열린다
     */
    private static SimpleAuthVerdict judge(CdpConnection connection, SimpleAuthRequest request,
        Function<String, Optional<SimpleAuthPlan.Target>> opener) {
        List<String> refs = new ArrayList<>(request.apps());
        request.fields().forEach(field -> refs.add(field.ref()));
        List<String> authRefs = new ArrayList<>(refs);
        refs.add(request.submit());
        if (request.fields().isEmpty()) {
            authRefs.add(request.submit());
        }
        if (request.entry() != null) {
            refs.add(request.entry());
        }
        long context = BrowserLoginDriver.isolatedContext(connection);
        JsonNode raw = BrowserLoginDriver.evaluate(connection, context, LoginScreenScript.authDigest(refs, authRefs));
        LoginScreenDigest digest = LoginScreenScript.digest(raw);
        String site = LoginSites.site(digest.host()).orElse("");
        if (!digest.https() || site.isEmpty() || BrowserTabControl.nonPublicAddress(digest.url())) {
            return SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.BLOCKED, site);
        }
        Map<String, Integer> numbers = LoginScreenScript.refs(raw);
        Map<Integer, String> signatures = digest.signatures();
        Map<String, LoginScreenDigest.Element> found = new LinkedHashMap<>();
        for (String ref : refs) {
            Optional<LoginScreenDigest.Element> element = digest.element(numbers.get(ref)).filter(each -> !each.disabled());
            if (element.isEmpty()) {
                return SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.INVALID, site);
            }
            found.put(ref, element.get());
        }
        if (new HashSet<>(refs).size() != refs.size() || request.apps().isEmpty()) {
            return SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.INVALID, site);
        }
        List<SimpleAuthPlan.Target> apps = new ArrayList<>();
        for (String ref : request.apps()) {
            LoginScreenDigest.Element app = found.get(ref);
            if (!pressable(app) || app.label().isBlank() || apps.stream().anyMatch(each -> each.label().equals(app.label()))) {
                return SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.INVALID, site);
            }
            apps.add(new SimpleAuthPlan.Target(signatures.get(app.n()), app.label()));
        }
        LoginScreenDigest.Element submit = found.get(request.submit());
        LoginScreenDigest.Element entry = request.entry() == null ? null : found.get(request.entry());
        if (!pressable(submit) || (entry != null && !pressable(entry))) {
            return SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.INVALID, site);
        }
        JsonNode authFields = LoginFormScript.value(raw).path("authFields");
        if (!authFields.isArray()) {
            return SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.UNREADABLE, site);
        }
        Set<Integer> scope = new HashSet<>();
        authFields.forEach(n -> scope.add(n.asInt()));
        Optional<SimpleAuthVerdict> refused = refusedFields(request, digest, found, scope, site);
        if (refused.isPresent()) {
            return refused.get();
        }
        List<Integer> selects = request.fields().stream().map(field -> found.get(field.ref())).filter(element -> element.tag().equals("select"))
            .map(LoginScreenDigest.Element::n).toList();
        Map<Integer, List<String>> options = selects.isEmpty() ? Map.of()
            : LoginScreenScript.options(BrowserLoginDriver.evaluate(connection, context, LoginScreenScript.options(selects)));
        List<SimpleAuthPlan.Field> fields = new ArrayList<>();
        for (SimpleAuthRequest.Field field : request.fields()) {
            LoginScreenDigest.Element element = found.get(field.ref());
            List<String> choices = options.getOrDefault(element.n(), List.of());
            if (element.tag().equals("select") && (choices.isEmpty() || new HashSet<>(choices).size() != choices.size())) {
                // 고를 것이 없거나 같은 글의 선택지가 둘이면 카드가 고른 글로 하나를 정하지 못한다
                return new SimpleAuthVerdict(SimpleAuthVerdict.Kind.REMOTE, null, site, "ambiguous_options");
            }
            fields.add(new SimpleAuthPlan.Field(field.kind(), new SimpleAuthPlan.Target(signatures.get(element.n()), element.label()), choices));
        }
        SimpleAuthPlan plan = new SimpleAuthPlan(digest.host(), apps, fields, new SimpleAuthPlan.Target(signatures.get(submit.n()), submit.label()),
            opener.apply(digest.url()).orElse(entry == null ? null : new SimpleAuthPlan.Target(signatures.get(entry.n()), entry.label())));
        return new SimpleAuthVerdict(SimpleAuthVerdict.Kind.CARD, plan, site, null);
    }


    /** 칸 목록을 카드로 받지 못할 까닭이다. 없으면 빈 값이다. */
    private static Optional<SimpleAuthVerdict> refusedFields(SimpleAuthRequest request, LoginScreenDigest digest,
        Map<String, LoginScreenDigest.Element> found, Set<Integer> scope, String site) {
        Set<String> kinds = new HashSet<>();
        Set<Integer> listed = new HashSet<>();
        for (SimpleAuthRequest.Field field : request.fields()) {
            LoginScreenDigest.Element element = found.get(field.ref());
            boolean select = element.tag().equals("select");
            boolean text = element.tag().equals("input") && TEXT_TYPES.contains(element.type());
            if (!SimpleAuthValues.KINDS.contains(field.kind()) || !kinds.add(field.kind()) || (!select && !text && !element.password())) {
                return Optional.of(SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.INVALID, site));
            }
            if (element.password() && !SimpleAuthValues.SECRET.equals(field.kind())) {
                // 비밀 칸은 주민등록번호 뒷자리로만 받는다. 모델이 다른 종류로 적었으면 사람이 화면에서 한다
                return Optional.of(new SimpleAuthVerdict(SimpleAuthVerdict.Kind.REMOTE, null, site, "unexpected_password"));
            }
            listed.add(element.n());
        }
        // 요약 상한으로 빠진 칸은 종류를 확인하지 못하므로 카드에 값을 받지 않는다.
        if (scope.stream().anyMatch(n -> digest.element(n).isEmpty())) {
            return Optional.of(new SimpleAuthVerdict(SimpleAuthVerdict.Kind.REMOTE, null, site, "incomplete_fields"));
        }
        return digest.elements().stream().filter(element -> element.frame() == 0 && !listed.contains(element.n()) && !element.disabled())
            .filter(element -> scope.contains(element.n()))
            .filter(element -> element.tag().equals("textarea") || (element.tag().equals("input") && OTHER_TEXT_TYPES.contains(element.type())))
            .findFirst().map(element -> new SimpleAuthVerdict(SimpleAuthVerdict.Kind.REMOTE, null, site, unlisted(element)));
    }


    /** 사이트가 name 에 개인 정보를 넣을 수 있어 정해진 이름만 남긴다. */
    private static String unlisted(LoginScreenDigest.Element element) {
        String type = element.tag().equals("textarea") ? "textarea" : element.type().isEmpty() ? "text" : element.type();
        String name = switch (element.name()) {
            case "name", "phone", "birth", "email", "password", "otp", "captcha", "search", "query" -> element.name();
            default -> "other";
        };
        return "unlisted_field type=" + type + " name=" + name;
    }


    /** 누를 수 있는 요소인가. 글자 칸과 고를 칸이 아니면 된다. */
    private static boolean pressable(LoginScreenDigest.Element element) {
        return !element.tag().equals("select") && !element.tag().equals("textarea")
            && !(element.tag().equals("input") && OTHER_TEXT_TYPES.contains(element.type()));
    }


    /**
     * 인증 탭에서 앱을 누르고 칸에 넣은 뒤 요청 단추를 누른다. 앱, 칸, 단추가 모두 같은 서명으로 다시 잡히고 넣기 경계를 지날 때만 한다. 하나라도 어긋나면
     * 넣은 칸을 비우고 빈 값을 돌려준다. 넣고 누르는 동안 원격 화면의 사람 입력을 버린다.
     *
     * @param app 누를 인증 앱의 화면 이름
     * @param values 화면이 묻는 칸의 값. 여기서 지우지 않는다
     */
    public Optional<SimpleAuthRequested> request(Long userId, LoginTab tab, SimpleAuthPlan plan, String app, SimpleAuthValues values) {
        try (BrowserUsageHandle ignored = driver.agentHold(userId, tab.tab())) {
            return driver.onTab(userId, tab.tab(), connection -> request(connection, plan, app, values).orElse(null));
        }
    }


    private Optional<SimpleAuthRequested> request(CdpConnection connection, SimpleAuthPlan plan, String app, SimpleAuthValues values) {
        Optional<SimpleAuthPlan.Target> chosen = plan.app(app);
        if (chosen.isEmpty()) {
            return Optional.empty();
        }
        LoginScreenDigest digest = read(connection);
        if (plan.entry() != null && resolve(digest, plan).isEmpty()) {
            // 간편인증 화면이 탭 전환 뒤에 있다. 여는 단추를 누르고 요소가 잡힐 때까지 기다린다
            if (!allowed(digest, plan) || !press(connection, digest, plan.entry())) {
                return Optional.empty();
            }
            digest = await(connection, plan);
        }
        if (!allowed(digest, plan) || resolve(digest, plan).isEmpty() || !press(connection, digest, chosen.get())) {
            return Optional.empty();
        }
        // 앱을 고르면 칸이 새로 그려지는 화면이 있어 다시 읽고 다시 찾는다
        digest = await(connection, plan);
        Optional<Map<String, LoginScreenDigest.Element>> fields = resolve(digest, plan);
        if (!allowed(digest, plan) || fields.isEmpty()) {
            return Optional.empty();
        }
        // 앱만 고르고 요청하는 화면은 넣을 칸이 없다. 칸의 문서는 넣을 칸이 있을 때만 쓴다
        LoginScreenDigest.Doc doc = fields.get().values().stream().findFirst().flatMap(digest::docOf).orElse(null);
        long context = BrowserLoginDriver.isolatedContext(connection);
        try {
            for (SimpleAuthPlan.Field field : plan.fields()) {
                LoginScreenDigest.Element element = fields.get().get(field.kind());
                byte[] value = values.get(field.kind()).orElseThrow();
                String text = new String(value, StandardCharsets.UTF_8);
                if (field.select()) {
                    if (!LoginScreenScript.ok(BrowserLoginDriver.evaluate(connection, context, LoginScreenScript.choose(doc.timeOrigin(), element, text)))) {
                        clear(connection);
                        return Optional.empty();
                    }
                    continue;
                }
                if (!LoginScreenScript.focus(connection, context, doc, element)) {
                    clear(connection);
                    return Optional.empty();
                }
                connection.send("Input.insertText", Map.of("text", text)).join();
            }
            if (!press(connection, digest, plan.submit())) {
                clear(connection);
                return Optional.empty();
            }
        } catch (RuntimeException ex) {
            // 넣는 도중 실패하면 이미 넣은 칸을 비운다
            clear(connection);
            throw ex;
        }
        return Optional.of(new SimpleAuthRequested(digest.timeOrigin(), digest.url()));
    }


    /** 요청 뒤의 인증 탭을 본다. 칸과 요청 단추가 모두 사라지고 문서나 주소가 바뀌었으면 끝이다(스펙 DECISION92). */
    public SimpleAuthWatch watch(Long userId, LoginTab tab, SimpleAuthPlan plan, SimpleAuthRequested requested) {
        return driver.onTab(userId, tab.tab(), connection -> {
            LoginScreenDigest digest = read(connection);
            boolean left = plan.fields().stream().anyMatch(field -> digest.bySignature(field.target().signature()).isPresent())
                || digest.bySignature(plan.submit().signature()).isPresent();
            boolean moved = digest.timeOrigin() != requested.origin() || !digest.url().equals(requested.url());
            return !left && moved && digest.https() ? SimpleAuthWatch.DONE : SimpleAuthWatch.WAITING;
        }).orElse(SimpleAuthWatch.GONE);
    }


    /** 인증 탭의 보이는 글자 칸과 고를 칸을 모두 비우고 탭을 닫은 뒤 닫힌 것을 확인했는지 돌려준다. 던지지 않는다. 잠금은 부르는 쪽이 놓는다. */
    public boolean clearAndClose(Long userId, LoginTab tab) {
        try {
            driver.onTab(userId, tab.tab(), connection -> {
                clear(connection);
                return true;
            });
        } catch (RuntimeException ex) {
            log.debug("simple auth tab clear failed cause={}", FailureCause.trace(ex));
        }
        return driver.close(userId, tab.tab(), Set.of());
    }


    /** 인증 탭은 우리가 연 탭이라 넣은 칸만 고르지 않고 보이는 글자 칸과 고를 칸을 모두 비운다. 요소가 다시 그려져 서명이 바뀌어도 값이 남지 않는다. */
    private static void clear(CdpConnection connection) {
        try {
            LoginScreenDigest digest = read(connection);
            List<LoginScreenDigest.Element> inputs = digest.elements().stream().filter(element -> element.frame() == 0)
                .filter(element -> element.tag().equals("select") || (element.tag().equals("input") && OTHER_TEXT_TYPES.contains(element.type()))).toList();
            LoginScreenScript.clear(connection, digest, inputs);
        } catch (IllegalStateException | CompletionException ex) {
            log.debug("simple auth clear failed cause={}", FailureCause.trace(ex));
        }
    }


    /** 요소가 모두 잡히거나 상한이 될 때까지 화면을 다시 읽는다. 마지막에 읽은 화면을 돌려준다. */
    private LoginScreenDigest await(CdpConnection connection, SimpleAuthPlan plan) {
        long deadline = System.nanoTime() + limit.toNanos();
        LoginScreenDigest digest = null;
        do {
            BrowserLoginDriver.sleep(poll);
            try {
                digest = read(connection);
            } catch (IllegalStateException | CompletionException ex) {
                // 문서가 바뀌는 중이다. 다음 차례에 다시 읽는다
                continue;
            }
            if (resolve(digest, plan).isPresent()) {
                return digest;
            }
        } while (System.nanoTime() < deadline);
        return digest == null ? read(connection) : digest;
    }


    /** 값을 넣어도 되는 화면인가. {@code https} 최상위이고 공개 웹 주소이며 판정 때와 같은 호스트다. */
    private static boolean allowed(LoginScreenDigest digest, SimpleAuthPlan plan) {
        return digest.https() && !BrowserTabControl.nonPublicAddress(digest.url()) && digest.host().equals(plan.host());
    }


    /** 앱과 요청 단추, 칸을 모두 서명으로 다시 찾는다. 하나라도 없거나 최상위 문서 밖이면 빈 값이다. 칸은 종류가 열쇠다. */
    private static Optional<Map<String, LoginScreenDigest.Element>> resolve(LoginScreenDigest digest, SimpleAuthPlan plan) {
        List<SimpleAuthPlan.Target> pressed = new ArrayList<>(plan.apps());
        pressed.add(plan.submit());
        if (pressed.stream().anyMatch(target -> find(digest, target).isEmpty())) {
            return Optional.empty();
        }
        Map<String, LoginScreenDigest.Element> fields = new LinkedHashMap<>();
        for (SimpleAuthPlan.Field field : plan.fields()) {
            Optional<LoginScreenDigest.Element> element = find(digest, field.target());
            if (element.isEmpty()) {
                return Optional.empty();
            }
            fields.put(field.kind(), element.get());
        }
        return Optional.of(fields);
    }


    private static Optional<LoginScreenDigest.Element> find(LoginScreenDigest digest, SimpleAuthPlan.Target target) {
        return digest.bySignature(target.signature()).flatMap(digest::element).filter(element -> element.frame() == 0 && !element.disabled());
    }


    /** 그 요소의 가운데를 누른다. 다시 찾지 못했거나 맨 위 요소가 아니면 거짓이다. */
    private static boolean press(CdpConnection connection, LoginScreenDigest digest, SimpleAuthPlan.Target target) {
        Optional<LoginScreenDigest.Element> element = find(digest, target);
        if (element.isEmpty()) {
            return false;
        }
        LoginScreenScript.Located located = LoginScreenScript.locate(connection, digest.docOf(element.get()).orElseThrow(), element.get());
        if (!located.ok()) {
            return false;
        }
        for (String type : List.of("mousePressed", "mouseReleased")) {
            connection.send("Input.dispatchMouseEvent", Map.of("type", type, "x", located.x(), "y", located.y(), "button", "left", "clickCount", 1)).join();
        }
        return true;
    }


    private static LoginScreenDigest read(CdpConnection connection) {
        return LoginScreenScript.digest(BrowserLoginDriver.evaluate(connection, BrowserLoginDriver.isolatedContext(connection), LoginScreenScript.DIGEST));
    }
}
