package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequested;
import com.bifos.assistant.browser.login.domain.type.SimpleAuthWatch;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthEntryOutcome;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequest;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthVerdict;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.OAuthRequests;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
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
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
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
 *
 * <p>간편인증 칸 앞의 화면(로그인 방식 고르기, 간편인증 탭)에서는 비서가 짚은 여는 항목 하나를 멈춘 탭에서 대신 누른다(「여는 항목 누르기」, 설계
 * DECISION14). 로그인 화면에서는 비서의 화면 조작이 거절되므로 이 길이 아니면 칸까지 가지 못한다. 누르는 것은 탭마다 한 번, 누를 수 있는 요소 하나뿐이다.
 * 글자 칸과 고를 칸, OAuth 승인 주소의 링크, {@code https} 공개 웹이 아닌 화면은 누르지 않는다. 누른 항목은 기억해 두고, 카드 요청이 여는 항목을 적지
 * 않으면 새로 연 인증 탭에서 그 화면을 다시 만들 때 쓴다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SimpleAuthScreens {

    /** 카드가 글자로 받는 칸의 {@code type} 이다. 비밀번호 칸은 따로 본다. */
    private static final Set<String> TEXT_TYPES = Set.of("", "text", "tel", "number");
    /** 카드가 받지 못하는 보이는 글자 칸의 {@code type} 이다. 이런 칸이 같은 양식에 남으면 원격 화면으로 간다. */
    private static final Set<String> OTHER_TEXT_TYPES = Set.of("", "text", "tel", "number", "email", "password", "search", "url");

    /** 누른 여는 항목을 기억하는 시간이다. 간편인증 카드가 열려 있을 수 있는 시간과 맞춘다. */
    private static final Duration REMEMBER_ENTRY = Duration.ofMinutes(10);

    private final BrowserLoginDriver driver;
    /** 사용자와 탭마다 누른 여는 항목이다. 다시 뜨면 잊고, 그때는 한 번 더 누를 수 있다. */
    private final Map<String, Pressed> pressed = new ConcurrentHashMap<>();
    /** 누른 뒤 화면이 바뀌기를 기다리는 간격과 상한이다. 테스트가 줄인다. */
    private volatile Duration poll = Duration.ofMillis(300);
    private volatile Duration limit = Duration.ofSeconds(5);


    void timing(Duration pollEvery, Duration upTo) {
        this.poll = pollEvery;
        this.limit = upTo;
    }


    /**
     * 비서가 적은 요소로 카드를 낼 수 있는지 본다. 칸은 글자 칸이나 고를 칸, 앱과 단추는 누를 수 있는 요소여야 하고, 비밀번호 칸은 주민등록번호 뒷자리로만
     * 받는다. 칸과 같은 양식(양식 밖 칸이면 문서 전체)에 목록에 없는 보이는 글자 칸이 있으면 원격 화면이다.
     */
    public SimpleAuthVerdict judge(Long userId, String tab, SimpleAuthRequest request) {
        return driver.onTab(userId, tab, connection -> judge(connection, request))
            .orElseGet(() -> SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.UNREADABLE, ""));
    }


    private static SimpleAuthVerdict judge(CdpConnection connection, SimpleAuthRequest request) {
        List<String> refs = new ArrayList<>(request.apps());
        request.fields().forEach(field -> refs.add(field.ref()));
        refs.add(request.submit());
        if (request.entry() != null) {
            refs.add(request.entry());
        }
        long context = BrowserLoginDriver.isolatedContext(connection);
        JsonNode raw = BrowserLoginDriver.evaluate(connection, context, LoginScreenScript.digest(refs));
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
        Optional<SimpleAuthVerdict.Kind> refused = refusedFields(request, digest, found);
        if (refused.isPresent()) {
            return SimpleAuthVerdict.of(refused.get(), site);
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
                return SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.REMOTE, site);
            }
            fields.add(new SimpleAuthPlan.Field(field.kind(), new SimpleAuthPlan.Target(signatures.get(element.n()), element.label()), choices));
        }
        SimpleAuthPlan plan = new SimpleAuthPlan(digest.host(), apps, fields, new SimpleAuthPlan.Target(signatures.get(submit.n()), submit.label()),
            entry == null ? null : new SimpleAuthPlan.Target(signatures.get(entry.n()), entry.label()));
        return new SimpleAuthVerdict(SimpleAuthVerdict.Kind.CARD, plan, site);
    }


    /** 칸 목록을 카드로 받지 못할 까닭이다. 없으면 빈 값이다. */
    private static Optional<SimpleAuthVerdict.Kind> refusedFields(SimpleAuthRequest request, LoginScreenDigest digest,
        Map<String, LoginScreenDigest.Element> found) {
        Set<String> kinds = new HashSet<>();
        Set<Integer> forms = new HashSet<>();
        for (SimpleAuthRequest.Field field : request.fields()) {
            LoginScreenDigest.Element element = found.get(field.ref());
            boolean select = element.tag().equals("select");
            boolean text = element.tag().equals("input") && TEXT_TYPES.contains(element.type());
            if (!SimpleAuthValues.KINDS.contains(field.kind()) || !kinds.add(field.kind()) || (!select && !text && !element.password())) {
                return Optional.of(SimpleAuthVerdict.Kind.INVALID);
            }
            if (element.password() && !SimpleAuthValues.SECRET.equals(field.kind())) {
                // 비밀 칸은 주민등록번호 뒷자리로만 받는다. 모델이 다른 종류로 적었으면 사람이 화면에서 한다
                return Optional.of(SimpleAuthVerdict.Kind.REMOTE);
            }
            forms.add(element.form());
        }
        Set<Integer> listed = new HashSet<>();
        request.fields().forEach(field -> listed.add(found.get(field.ref()).n()));
        boolean wholeDocument = forms.isEmpty() || forms.contains(-1);
        boolean others = digest.elements().stream().filter(element -> element.frame() == 0 && !listed.contains(element.n()) && !element.disabled())
            .filter(element -> wholeDocument || forms.contains(element.form()))
            .anyMatch(element -> element.tag().equals("textarea") || (element.tag().equals("input") && OTHER_TEXT_TYPES.contains(element.type())));
        return others ? Optional.of(SimpleAuthVerdict.Kind.REMOTE) : Optional.empty();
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
            log.debug("simple auth tab clear failed kind={}", ex.getClass().getSimpleName());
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
            log.debug("simple auth clear failed kind={}", ex.getClass().getSimpleName());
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


    /** 그 탭에서 비서가 적은 여는 항목({@code ref}, 읽기 도구의 요소 번호)을 누르고 간편인증 칸이 나오는지 본다. 탭마다 한 번만 누른다. */
    public SimpleAuthEntryOutcome openEntry(Long userId, String tab, String ref) {
        String key = entryKey(userId, tab);
        if (remembered(key).isPresent()) {
            return SimpleAuthEntryOutcome.ALREADY;
        }
        // 누르는 동안 탭을 에이전트 쪽으로 쥔다. 카드의 인증 탭과 같다
        try (BrowserUsageHandle ignored = driver.agentHold(userId, tab)) {
            return driver.onTab(userId, tab, connection -> openEntry(connection, key, ref)).orElse(SimpleAuthEntryOutcome.UNREADABLE);
        }
    }


    /** 그 탭에서 이 도구가 누른 여는 항목이다. 판정한 화면과 호스트가 같을 때만 준다. */
    public Optional<SimpleAuthPlan.Target> pressedEntry(Long userId, String tab, String host) {
        return remembered(entryKey(userId, tab)).filter(each -> each.host().equals(host)).map(Pressed::entry);
    }


    private SimpleAuthEntryOutcome openEntry(CdpConnection connection, String key, String ref) {
        long context = BrowserLoginDriver.isolatedContext(connection);
        JsonNode raw = BrowserLoginDriver.evaluate(connection, context, LoginScreenScript.digest(List.of(ref)));
        LoginScreenDigest digest = LoginScreenScript.digest(raw);
        if (!digest.https() || LoginSites.site(digest.host()).isEmpty() || BrowserTabControl.nonPublicAddress(digest.url())) {
            return SimpleAuthEntryOutcome.BLOCKED;
        }
        Optional<LoginScreenDigest.Element> element = digest.element(LoginScreenScript.refs(raw).get(ref))
            .filter(each -> each.frame() == 0 && !each.disabled() && pressable(each));
        if (element.isEmpty()) {
            return SimpleAuthEntryOutcome.INVALID;
        }
        SimpleAuthPlan.Target target = new SimpleAuthPlan.Target(digest.signatures().get(element.get().n()), element.get().label());
        Set<String> before = fieldSignatures(digest);
        // 누르기 전에 적는다. 누르다 실패해도 같은 탭에서 다시 누르지 않는다
        pressed.put(key, new Pressed(digest.host(), target, System.nanoTime()));
        if (!press(connection, digest, target)) {
            return SimpleAuthEntryOutcome.INVALID;
        }
        log.info("simple auth entry pressed");
        String site = LoginSites.site(digest.host()).orElseThrow();
        return awaitFields(connection, digest.timeOrigin(), site, before) ? SimpleAuthEntryOutcome.OPENED : SimpleAuthEntryOutcome.NO_FIELDS;
    }


    /**
     * 새 글자 칸(이름, 생년월일, 휴대폰 같은 본인 정보 칸이 될 수 있는 것)이 나올 때까지 다시 읽는다. 문서가 바뀌었으면 보이는 글자 칸이 모두 새 칸이다. 누른 뒤
     * 다른 사이트나 OAuth 승인 주소, {@code https} 공개 웹이 아닌 주소로 옮겨 갔으면 칸이 나오지 않은 것으로 끝낸다. 요약의 링크 목적지는 호스트뿐이라 누르기 전에는
     * 승인 주소를 알 수 없다. 누르기 전 경계는 {@code mcp} 의 여는 항목 확인이 갖는다.
     */
    private boolean awaitFields(CdpConnection connection, double origin, String site, Set<String> before) {
        long deadline = System.nanoTime() + limit.toNanos();
        do {
            BrowserLoginDriver.sleep(poll);
            LoginScreenDigest digest;
            try {
                digest = read(connection);
            } catch (IllegalStateException | CompletionException ex) {
                // 문서가 바뀌는 중이다. 다음 차례에 다시 읽는다
                continue;
            }
            if (!digest.https() || BrowserTabControl.nonPublicAddress(digest.url()) || OAuthRequests.authorize(digest.url())
                || LoginSites.site(digest.host()).filter(site::equals).isEmpty()) {
                log.info("simple auth entry left the site");
                return false;
            }
            Set<String> now = fieldSignatures(digest);
            if (digest.timeOrigin() != origin ? !now.isEmpty() : !before.containsAll(now)) {
                return true;
            }
        } while (System.nanoTime() < deadline);
        return false;
    }


    private static Set<String> fieldSignatures(LoginScreenDigest digest) {
        Map<Integer, String> signatures = digest.signatures();
        return digest.elements().stream().filter(each -> each.frame() == 0 && !each.disabled())
            .filter(each -> each.password() || (each.tag().equals("input") && TEXT_TYPES.contains(each.type())))
            .map(each -> signatures.get(each.n())).collect(Collectors.toSet());
    }


    private Optional<Pressed> remembered(String key) {
        long now = System.nanoTime();
        pressed.values().removeIf(each -> now - each.at() > REMEMBER_ENTRY.toNanos());
        return Optional.ofNullable(pressed.get(key));
    }


    private static String entryKey(Long userId, String tab) {
        return userId + "\n" + tab;
    }


    private record Pressed(String host, SimpleAuthPlan.Target entry, long at) {
    }
}
