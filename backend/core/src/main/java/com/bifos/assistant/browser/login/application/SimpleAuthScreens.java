package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.BrowserHumanStops;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.login.application.dto.PaymentIdentityOutcome;
import com.bifos.assistant.browser.login.application.dto.LoginElementPick;
import com.bifos.assistant.browser.login.application.dto.LoginServiceScreen;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthEntry;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequest;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequested;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthToggle;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthVerdict;
import com.bifos.assistant.browser.login.application.port.SimpleAuthOpeners;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.browser.login.domain.type.SimpleAuthWatch;
import com.bifos.assistant.shared.error.FailureCause;
import com.bifos.assistant.shared.util.Sha256;
import java.nio.CharBuffer;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * 간편인증 카드의 화면 일이다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」).
 *
 * <p>비서가 적은 요소를 멈춘 탭에서 브라우저 서비스로 읽어 카드로 받을 수 있는지 판정하고, 로그인 잠금 아래 새로 연 인증 창에서 서비스의 간편인증 요청
 * ({@code login.auth}) 한 번으로 앱을 누르고 칸에 넣은 뒤 요청 단추를 누른다. 요소는 서비스가 읽을 때 정한 서명으로 다시 찾는다. 앱, 칸, 단추는 한 문서에
 * 있어야 하고, 그 문서는 최상위이거나 최상위와 출처가 같은 끼워진 화면이다(browser-service 설계 DECISION42). 값은 {@code https} 공개 웹 주소이고 판정 때와
 * 같은 호스트인 화면에만 넣는다. 값, 주소, 화면 글을 로그와 예외에 넣지 않는다. 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SimpleAuthScreens {

    /** 카드가 글자로 받는 칸의 {@code type} 이다. 비밀번호 칸은 따로 본다. */
    private static final Set<String> TEXT_TYPES = Set.of("", "text", "tel", "number");
    /** 카드가 받지 못하는 보이는 글자 칸의 {@code type} 이다. 이런 칸이 같은 양식에 남으면 원격 화면으로 간다. */
    private static final Set<String> OTHER_TEXT_TYPES = Set.of("", "text", "tel", "number", "email", "password", "search", "url");
    /** 앱을 누르기 전에는 보이지 않는 칸과 단추에 주는 자리 번호의 시작이다. 서비스가 앱을 누른 뒤 서명으로 다시 찾아 바꾼다. */
    private static final int UNSEEN = 100_000;
    /** 브라우저 서비스가 받는 선택지의 수와 글자 수 상한이다(browser-image/service/login-request.ts). */
    private static final int MAX_OPTIONS = 30;
    private static final int MAX_OPTION_CHARS = 40;
    /** 비서에게 알리는 빠진 칸의 수와 이름표 글자 수 상한이다. */
    private static final int MAX_MISSING = 3;
    private static final int MAX_MISSING_LABEL = 40;

    /** 비서에게 보이는 켜고 끄는 칸의 수다. 넘으면 모두 보이지 못하므로 사람이 화면에서 한다. */
    private static final int MAX_TOGGLES = 20;
    /** 누른 뒤의 화면을 다시 읽을 때 사이트가 화면을 바꿀 틈이다. */
    private static final Duration AGAIN = Duration.ofSeconds(2);

    private final BrowserLoginDriver driver;
    private final SimpleAuthOpeners openers;
    private final LoginReads reads;
    private final BrowserLoginLink service;
    private final BrowserTabControl tabs;
    private final BrowserScreenLink screenLink;
    private final BrowserHumanStops holds;
    private final BrowserOwnership owners;
    private final BackgroundTasks background;


    /**
     * 비서가 적은 요소로 카드를 낼 수 있는지 본다. 칸은 글자 칸이나 고를 칸, 앱과 단추는 누를 수 있는 요소여야 하고, 비밀번호 칸은 주민등록번호 뒷자리로만
     * 받는다. 간편인증 범위에 목록에 없는 보이는 글자 칸이 있으면 원격 화면이다.
     */
    public SimpleAuthVerdict judge(BrowserKey browserKey, String tab, SimpleAuthRequest request) {
        return driver.onService(browserKey, target -> judge(target, tab, request, url -> openers.opener(browserKey, tab, url)))
            .orElseGet(() -> SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.UNREADABLE, ""));
    }


    /**
     * 비서가 짚은 간편인증 여는 항목을 그 탭에서 읽어 서명과 화면 이름표로 바꾼다(설계 「PR8c 여는 항목 대신 누르기」). 서버가 그 항목을 대신 누른 뒤 인증 탭에서
     * 같은 화면을 다시 만들 때 이 서명으로 찾는다. {@code https} 최상위 공개 웹 화면의 누를 수 있는 요소가 아니면 빈 값이다.
     *
     * @param ref 읽기 도구의 요소 번호
     */
    public Optional<SimpleAuthEntry> entry(BrowserKey browserKey, String tab, String ref) {
        return driver.onService(browserKey, target -> {
            LoginServiceScreen screen = work(target, tab, List.of(ref), List.of());
            LoginScreenDigest digest = screen.digest();
            if (!digest.https() || LoginSites.site(digest.host()).isEmpty() || BrowserTabControl.nonPublicAddress(digest.url())) {
                return null;
            }
            return Optional.ofNullable(screen.refs().get(ref)).flatMap(digest::element)
                .filter(element -> element.frame() == 0 && !element.disabled() && pressable(element))
                .flatMap(element -> screen.pick(element.n())
                    .map(pick -> new SimpleAuthEntry(digest.url(), new SimpleAuthPlan.Target(pick.signature(), element.label()))))
                .orElse(null);
        });
    }


    /** 멈춘 작업 탭을 읽는다. 최상위 호스트를 먼저 읽고 그 호스트로 요소 번호와 간편인증 범위를 함께 읽는다. */
    private LoginServiceScreen work(Target target, String tab, List<String> refs, List<String> authRefs) {
        String host = reads.top(target, tab, "work", BrowserScreenLink.LOGIN).host();
        return reads.readAt(target, tab, "work", host, refs, authRefs, BrowserScreenLink.LOGIN);
    }


    /**
     * @param opener 그 주소의 화면에서 서버가 대신 누른 여는 항목. 있으면 비서가 적은 여는 항목 대신 쓴다. 새로 연 인증 탭은 누르기 전의 화면으로 열린다
     */
    private SimpleAuthVerdict judge(Target target, String tab, SimpleAuthRequest request, Function<String, Optional<SimpleAuthPlan.Target>> opener) {
        List<String> refs = new ArrayList<>(request.apps());
        request.fields().forEach(field -> refs.add(field.ref()));
        List<String> authRefs = new ArrayList<>(refs);
        refs.add(request.submit());
        // 서비스는 값을 넣기 직전에 요청 단추까지 담는 범위의 칸을 본다. 카드를 띄우기 전에도 같은 범위를 본다
        authRefs.add(request.submit());
        if (request.entry() != null) {
            refs.add(request.entry());
        }
        LoginServiceScreen screen = work(target, tab, refs, authRefs);
        LoginScreenDigest digest = screen.digest();
        String site = LoginSites.site(digest.host()).orElse("");
        if (!digest.https() || site.isEmpty() || BrowserTabControl.nonPublicAddress(digest.url())) {
            return SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.BLOCKED, site);
        }
        Map<String, LoginScreenDigest.Element> found = new LinkedHashMap<>();
        for (String ref : refs) {
            Optional<LoginScreenDigest.Element> element = Optional.ofNullable(screen.refs().get(ref)).flatMap(digest::element)
                .filter(each -> !each.disabled() && screen.pick(each.n()).isPresent());
            if (element.isEmpty()) {
                return SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.INVALID, site);
            }
            found.put(ref, element.get());
        }
        if (new HashSet<>(refs).size() != refs.size() || request.apps().isEmpty()) {
            return SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.INVALID, site);
        }
        // 앱, 칸, 요청 단추는 한 문서에 있어야 서비스가 한 문서에서 다시 찾는다. 여는 항목은 최상위에서 누른다
        Set<Integer> frames = new HashSet<>();
        found.forEach((ref, element) -> {
            if (!ref.equals(request.entry())) {
                frames.add(element.frame());
            }
        });
        if (frames.size() != 1) {
            return new SimpleAuthVerdict(SimpleAuthVerdict.Kind.REMOTE, null, site, "split_frames");
        }
        int frame = frames.iterator().next();
        List<SimpleAuthPlan.Target> apps = new ArrayList<>();
        for (String ref : request.apps()) {
            LoginScreenDigest.Element app = found.get(ref);
            if (!pressable(app) || app.label().isBlank() || apps.stream().anyMatch(each -> each.label().equals(app.label()))) {
                return SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.INVALID, site);
            }
            apps.add(target(screen, app));
        }
        LoginScreenDigest.Element submit = found.get(request.submit());
        LoginScreenDigest.Element entry = request.entry() == null ? null : found.get(request.entry());
        if (!pressable(submit) || (entry != null && !pressable(entry))) {
            return SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.INVALID, site);
        }
        if (entry != null && entry.frame() != 0) {
            return new SimpleAuthVerdict(SimpleAuthVerdict.Kind.REMOTE, null, site, "split_frames");
        }
        SimpleAuthPlan.Target opening = opener.apply(digest.url()).orElse(entry == null ? null : target(screen, entry));
        if (opening != null && frame != 0) {
            return new SimpleAuthVerdict(SimpleAuthVerdict.Kind.REMOTE, null, site, "split_frames");
        }
        Optional<SimpleAuthVerdict> refused = refusedFields(request, digest, found, screen.authFields(), site, frame);
        if (refused.isPresent()) {
            return refused.get();
        }
        List<LoginScreenDigest.Element> toggles = toggles(digest, found, screen, frame);
        Map<String, LoginScreenDigest.Element> byId = new LinkedHashMap<>();
        toggles.forEach(element -> byId.put(toggleId(screen, element), element));
        if (byId.size() != toggles.size() || toggles.size() > MAX_TOGGLES) {
            // 서명이 같은 칸이 둘이면 비서가 고른 칸을 하나로 정하지 못한다
            return new SimpleAuthVerdict(SimpleAuthVerdict.Kind.REMOTE, null, site, "ambiguous_agree");
        }
        if (request.agree() == null && !toggles.isEmpty()) {
            log.info("simple auth card stopped stage=missing_agree count={}", toggles.size());
            return new SimpleAuthVerdict(SimpleAuthVerdict.Kind.MISSING_AGREE, null, site, null,
                byId.entrySet().stream().map(each -> new SimpleAuthToggle(each.getKey(), shortLabel(each.getValue()))).toList());
        }
        List<String> agreed = request.agree() == null ? List.of() : request.agree();
        if (!byId.keySet().containsAll(agreed)) {
            return SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.INVALID, site);
        }
        SimpleAuthPlan.Field prefix = null;
        List<SimpleAuthPlan.Field> fields = new ArrayList<>();
        for (SimpleAuthRequest.Field field : request.fields()) {
            LoginScreenDigest.Element element = found.get(field.ref());
            List<String> choices = screen.options().getOrDefault(element.n(), List.of());
            if (element.tag().equals("select") && !choosable(choices)) {
                // 고를 것이 없거나 같은 글의 선택지가 둘이면 카드가 고른 글로 하나를 정하지 못한다. 서비스가 받지 않는 선택지도 누른 뒤 실패하게 두지 않는다
                return new SimpleAuthVerdict(SimpleAuthVerdict.Kind.REMOTE, null, site, "ambiguous_options");
            }
            SimpleAuthPlan.Field planned = new SimpleAuthPlan.Field(field.kind(), target(screen, element), element.tag().equals("select") ? choices : List.of(),
                field.digits());
            if (SimpleAuthPlan.PHONE_PREFIX.equals(field.kind())) {
                prefix = planned;
            } else {
                fields.add(planned);
            }
        }
        SimpleAuthPlan plan = new SimpleAuthPlan(digest.host(), apps, fields, target(screen, submit), opening, prefix,
            agreed.stream().distinct().map(id -> target(screen, byId.get(id))).toList());
        return new SimpleAuthVerdict(SimpleAuthVerdict.Kind.CARD, plan, site, null);
    }


    /** 간편인증 범위에 있고 비서가 다른 쓰임으로 적지 않은 켜고 끄는 칸이다. 이름표만 그리는 숨은 체크 상자도 요약에 들어 있다. */
    private static List<LoginScreenDigest.Element> toggles(LoginScreenDigest digest, Map<String, LoginScreenDigest.Element> found, LoginServiceScreen screen,
        int frame) {
        Set<Integer> listed = found.values().stream().map(LoginScreenDigest.Element::n).collect(Collectors.toSet());
        return digest.elements().stream()
            .filter(element -> element.frame() == frame && screen.authFields().contains(element.n()) && !listed.contains(element.n()))
            .filter(element -> !element.disabled() && screen.pick(element.n()).isPresent())
            .filter(element -> "checkbox".equals(element.type()) || "checkbox".equals(element.role()) || "switch".equals(element.role())).toList();
    }


    private static String toggleId(LoginServiceScreen screen, LoginScreenDigest.Element element) {
        return "c" + Sha256.hex16(screen.pick(element.n()).orElseThrow().signature()).substring(0, 12);
    }


    private static boolean choosable(List<String> choices) {
        return !choices.isEmpty() && choices.size() <= MAX_OPTIONS && new HashSet<>(choices).size() == choices.size()
            && choices.stream().allMatch(choice -> !choice.isEmpty() && choice.length() <= MAX_OPTION_CHARS);
    }


    /** 요소의 서비스 서명과 화면 이름표다. */
    private static SimpleAuthPlan.Target target(LoginServiceScreen screen, LoginScreenDigest.Element element) {
        return new SimpleAuthPlan.Target(screen.pick(element.n()).orElseThrow().signature(), element.label());
    }


    /** 칸 목록을 카드로 받지 못할 까닭이다. 없으면 빈 값이다. 목록에 없는 칸은 칸이 든 문서({@code frame})에서만 찾는다. */
    private static Optional<SimpleAuthVerdict> refusedFields(SimpleAuthRequest request, LoginScreenDigest digest,
        Map<String, LoginScreenDigest.Element> found, Set<Integer> scope, String site, int frame) {
        Set<String> kinds = new HashSet<>();
        Set<Integer> listed = new HashSet<>();
        for (SimpleAuthRequest.Field field : request.fields()) {
            LoginScreenDigest.Element element = found.get(field.ref());
            boolean select = element.tag().equals("select");
            boolean text = element.tag().equals("input") && TEXT_TYPES.contains(element.type());
            boolean prefix = SimpleAuthPlan.PHONE_PREFIX.equals(field.kind());
            if (prefix && !select) {
                return Optional.of(SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.INVALID, site));
            }
            if (!SimpleAuthValues.FIELD_KINDS.contains(field.kind()) || !kinds.add(field.kind()) || (!select && !text && !element.password())) {
                return Optional.of(SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.INVALID, site));
            }
            if (element.password() && !SimpleAuthValues.SECRET.equals(field.kind())) {
                // 비밀 칸은 주민등록번호 뒷자리로만 받는다. 모델이 다른 종류로 적었으면 사람이 화면에서 한다
                return Optional.of(new SimpleAuthVerdict(SimpleAuthVerdict.Kind.REMOTE, null, site, "unexpected_password"));
            }
            listed.add(element.n());
        }
        if (kinds.contains(SimpleAuthPlan.PHONE_PREFIX) && request.fields().stream()
            .noneMatch(field -> SimpleAuthPlan.PHONE.equals(field.kind()) && !found.get(field.ref()).tag().equals("select"))) {
            // 앞자리만 고르고 나머지 번호를 넣을 글자 칸이 없으면 번호를 나눠 넣지 못한다
            return Optional.of(SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.INVALID, site));
        }
        // 요약 상한으로 빠진 칸은 종류를 확인하지 못하므로 카드에 값을 받지 않는다.
        if (scope.stream().anyMatch(n -> digest.element(n).isEmpty())) {
            return Optional.of(new SimpleAuthVerdict(SimpleAuthVerdict.Kind.REMOTE, null, site, "incomplete_fields"));
        }
        // 서비스는 넣기 직전에 이 범위의 값 칸이 모두 요청에 있는지 본다(login-fill.ts 의 checkAuth). 꺼진 칸도 세므로 여기서도 센다
        List<LoginScreenDigest.Element> left = digest.elements().stream()
            .filter(element -> element.frame() == frame && !listed.contains(element.n()) && scope.contains(element.n())).toList();
        Optional<SimpleAuthVerdict> text = left.stream()
            .filter(element -> element.tag().equals("textarea") || (element.tag().equals("input") && OTHER_TEXT_TYPES.contains(element.type())))
            .findFirst().map(element -> new SimpleAuthVerdict(SimpleAuthVerdict.Kind.REMOTE, null, site, unlisted(element)));
        List<LoginScreenDigest.Element> selects = left.stream().filter(element -> element.tag().equals("select")).toList();
        if (text.isPresent() || selects.isEmpty()) {
            return text;
        }
        if (selects.stream().anyMatch(LoginScreenDigest.Element::disabled)) {
            // 꺼진 칸은 비서가 더해도 받지 못한다. 앞 단계를 마쳐야 켜지는 칸일 수 있어 사람이 화면에서 한다
            return Optional.of(new SimpleAuthVerdict(SimpleAuthVerdict.Kind.REMOTE, null, site, "disabled_select"));
        }
        log.info("simple auth card stopped stage=missing_select count={}", selects.size());
        return Optional.of(new SimpleAuthVerdict(SimpleAuthVerdict.Kind.MISSING_SELECT, null, site,
            selects.stream().limit(MAX_MISSING).map(SimpleAuthScreens::shortLabel).collect(Collectors.joining(", "))));
    }


    /** 사이트가 쓴 이름표를 한 줄로 줄여 짧게 자른다. */
    private static String shortLabel(LoginScreenDigest.Element element) {
        String label = element.label().replaceAll("[\\p{Cntrl}\\p{Cf}<>\\s]+", " ").strip();
        return label.isEmpty() ? "이름 없는 칸" : label.length() > MAX_MISSING_LABEL ? label.substring(0, MAX_MISSING_LABEL) : label;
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


    /** 켜고 끄는 칸인가. */
    private static boolean toggle(LoginScreenDigest.Element element) {
        return element.tag().equals("input") ? element.type().equals("checkbox") : element.role().equals("checkbox") || element.role().equals("switch");
    }


    /**
     * 인증 창에서 앱을 누르고 칸에 넣은 뒤 요청 단추를 누른다({@code login.auth}). 서비스가 앱을 누른 뒤 새로 그린 화면에서 칸, 선택지와 단추를 서명으로 다시
     * 찾고 넣기 경계를 지날 때만 넣는다. 하나라도 어긋나면 넣은 칸을 비우고 빈 값을 돌려준다. 넣고 누르는 동안 원격 화면의 사람 입력을 버린다. 응답을 잃거나 시간을
     * 넘기면 요청했는지 모르므로 다시 보내지 않고 {@code unsure} 로 돌려준다.
     *
     * @param app 누를 인증 앱의 화면 이름
     * @param values 화면이 묻는 칸의 값. 여기서 지우지 않는다
     * @return 요청했거나 요청했는지 모르는 문서. 요청하지 못했으면 빈 값이다
     */
    public Optional<SimpleAuthRequested> request(BrowserKey browserKey, LoginTab tab, SimpleAuthPlan plan, String app, SimpleAuthValues values) {
        Optional<SimpleAuthPlan.Target> chosen = plan.app(app);
        if (chosen.isEmpty()) {
            return Optional.empty();
        }
        try (BrowserUsageHandle ignored = driver.agentHold(browserKey, tab.tab())) {
            return driver.onService(browserKey, target -> request(target, tab, plan, chosen.get(), values).orElse(null));
        }
    }


    private Optional<SimpleAuthRequested> request(Target target, LoginTab tab, SimpleAuthPlan plan, SimpleAuthPlan.Target app, SimpleAuthValues values) {
        LoginServiceScreen screen = read(target, tab, plan);
        if (!allowed(screen.digest(), plan)) {
            log.info("simple auth request stopped stage=screen");
            return Optional.empty();
        }
        Optional<LoginElementPick> appPick = pick(screen, app);
        // 간편인증 화면이 탭 전환 뒤에 있으면 서비스가 여는 항목을 먼저 누르고 앱을 서명으로 찾는다
        Optional<LoginElementPick> entry = appPick.isPresent() || plan.entry() == null ? Optional.empty() : pick(screen, plan.entry());
        Optional<LoginElementPick> anchor = appPick.or(() -> entry);
        if (anchor.isEmpty()) {
            // 앱도 여는 항목도 새 문서에 없다. 화면 글은 남기지 않는다
            log.info("simple auth request stopped stage=app entry={}", plan.entry() != null);
            return Optional.empty();
        }
        Map<String, Object> request = new HashMap<>();
        request.put("tabId", tab.tab());
        request.put("purpose", "auth");
        request.put("site", LoginReads.site(plan.host()));
        request.put("host", plan.host());
        request.put("documents", screen.documents());
        request.put("frameId", anchor.get().frameId());
        request.put("app", appPick.map(LoginElementPick::request).orElseGet(() -> unseen(app, 0)));
        entry.ifPresent(pick -> request.put("entry", pick.request()));
        request.put("submit", pick(screen, plan.submit()).map(LoginElementPick::request).orElseGet(() -> unseen(plan.submit(), 1)));
        List<Map<String, Object>> fields = new ArrayList<>();
        Map<String, char[]> sent = new LinkedHashMap<>();
        int slot = 2;
        for (SimpleAuthPlan.Field field : plan.fields()) {
            Map<String, Object> each = new HashMap<>(pick(screen, field.target()).map(LoginElementPick::request).orElse(unseen(field.target(), slot)));
            slot++;
            each.put("kind", field.kind());
            if (field.select()) {
                each.put("options", field.options());
            }
            fields.add(each);
            sent.put(field.kind(), LoginFill.chars(values.get(field.kind()).orElseThrow()));
        }
        if (plan.phonePrefix() != null) {
            // 서비스가 휴대폰 번호 하나를 앞 세 자리와 나머지로 나눈다. 앞자리 값은 따로 보내지 않는다
            Map<String, Object> prefix = new HashMap<>(pick(screen, plan.phonePrefix().target()).map(LoginElementPick::request)
                .orElse(unseen(plan.phonePrefix().target(), slot)));
            prefix.put("kind", SimpleAuthPlan.PHONE_PREFIX);
            prefix.put("options", plan.phonePrefix().options());
            fields.add(prefix);
            sent.computeIfPresent(SimpleAuthPlan.PHONE, (kind, chars) -> digits(chars));
            if (!sent.containsKey(SimpleAuthPlan.PHONE) || !plan.takesPhone(CharBuffer.wrap(sent.get(SimpleAuthPlan.PHONE)))) {
                sent.values().forEach(chars -> Arrays.fill(chars, '\0'));
                log.info("simple auth request stopped stage=phone");
                return Optional.empty();
            }
        }
        List<Map<String, Object>> agree = new ArrayList<>();
        for (SimpleAuthPlan.Target term : plan.agree()) {
            slot++;
            agree.add(pick(screen, term).map(LoginElementPick::request).orElse(unseen(term, slot)));
        }
        if (!agree.isEmpty()) {
            request.put("agree", agree);
        }
        if (!plan.radios().isEmpty()) {
            request.put("radios", plan.radios().stream().map(SimpleAuthPlan.Radio::id).toList());
        }
        request.put("fields", fields);
        request.put("values", sent);
        try {
            JsonNode answer = service.call(target, BrowserLoginLink.Action.AUTH, request);
            if (answer.path("agree_changed").isArray() && !answer.path("agree_changed").isEmpty()) {
                return Optional.of(SimpleAuthRequested.stopped(answer.path("agree_changed").valueStream().map(name -> name.asString("")).toList(),
                    answer.path("changed_radios").valueStream().map(radio -> new SimpleAuthToggle(radio.path("id").asString(""), radio.path("label").asString(""))).toList()));
            }
            if (!answer.path("submitted").asBoolean(false) || !answer.path("timeOrigin").isNumber() || !answer.path("url").isString()) {
                return Optional.of(unsure(screen, anchor.get().frameId()).withKeptRadios(plan.radios()));
            }
            Set<String> kept = answer.path("kept_radios").valueStream().map(id -> id.asString("")).collect(Collectors.toSet());
            return Optional.of(new SimpleAuthRequested(answer.path("timeOrigin").asDouble(), LoginScreenDigest.pathOnly(answer.path("url").asString()),
                anchor.get().frameId(), false, answer.path("alert").asString(null)).withKeptRadios(plan.radios().stream().filter(radio -> kept.contains(radio.id())).toList()));
        } catch (BrowserLoginLink.Refused refused) {
            log.info("simple auth request refused code={}", refused.code());
            // 시간 초과는 누른 뒤일 수 있다. 다시 요청하지 않게 모름으로 둔다
            return "timeout".equals(refused.code()) ? Optional.of(unsure(screen, anchor.get().frameId()).withKeptRadios(plan.radios())) : Optional.empty();
        } catch (RuntimeException ex) {
            log.warn("simple auth reply lost cause={}", FailureCause.trace(ex));
            return Optional.of(unsure(screen, anchor.get().frameId()).withKeptRadios(plan.radios()));
        } finally {
            sent.values().forEach(chars -> Arrays.fill(chars, '\0'));
        }
    }


    /** 번호에서 숫자만 남기고 받은 배열은 지운다. {@code 010-0000-0000} 처럼 적은 번호도 나눠 넣는다. */
    private static char[] digits(char[] chars) {
        char[] kept = new char[chars.length];
        int count = 0;
        for (char each : chars) {
            if (each >= '0' && each <= '9') {
                kept[count++] = each;
            }
        }
        char[] result = Arrays.copyOf(kept, count);
        Arrays.fill(kept, '\0');
        Arrays.fill(chars, '\0');
        return result;
    }


    /**
     * 승인한 구매가 연 결제 창에 휴대폰 번호와 생년월일을 넣고 요청 단추를 한 번 누른다. 사이트가 연 그 창에 결제 세션이 있어 새 로그인 창을 열지 않는다. 적은 칸과
     * 단추를 다시 읽어 확인한 뒤에만 값을 꺼내고, 비밀번호 칸이나 적지 않은 글자 칸이 있으면 꺼내지 않는다. 보낸 뒤의 실패는 눌렀는지 모르므로 다시 보내지 않는다.
     *
     * <p>비서의 다른 화면 조작처럼 사람 차지가 시작되면 멈추게 등록하고, 약관을 기록하기 전과 값을 꺼내기 직전, 보내기 직전에 사람이 넘겨받았는지 다시 본다. 넘겨받았으면
     * 보내지 않고, 보낸 뒤 넘겨받으면 이 요청의 번호로 멈춤을 보내고 요청됐는지 모르는 것으로 본다.
     *
     * @param document 부른 쪽이 결제 문서로 확인한 문서가 열린 시각. 지금 문서와 다르면 값을 꺼내지 않는다. 그 뒤 문서가 바뀌면 서비스가 누르기 직전까지 거절한다
     * @param since 부른 쪽이 결제 문서로 확인한 화면이 켜진 시각. 브라우저가 다시 켜지거나 화면을 다른 일에 내주면 지금 시각과 달라져 값을 꺼내지 않는다
     * @param request 앱과 여는 항목 없이 칸과 요청 단추만 적은 요소
     * @param agree 값을 넣기 전에 켤 필수 약관의 체크 칸. 어느 약관이 필수인지는 비서가 화면을 보고 정하고 여기서는 켜고 끄는 칸인지만 본다
     * @param agreeing 약관을 켜기 전에 그 이름을 받아 기록한다. 던지면 켜지 않고 값도 꺼내지 않는다
     * @param opening 확인을 지난 뒤 넣을 값을 꺼낸다. 여기서 받은 값은 지운다
     */
    public PaymentIdentityOutcome requestPayment(BrowserKey browserKey, String tab, String document, Instant since, SimpleAuthRequest request,
        List<String> agree, Consumer<List<String>> agreeing, Supplier<Optional<SimpleAuthValues>> opening) {
        RunningBrowser browser = tabs.running(browserKey).orElse(null);
        if (browser == null) {
            return PaymentIdentityOutcome.UNREADABLE;
        }
        Target container = new Target(browser.browser().containerId(), browser.cdp());
        String actId = UUID.randomUUID().toString();
        AtomicBoolean sent = new AtomicBoolean();
        AtomicBoolean taken = new AtomicBoolean();
        BooleanSupplier human = () -> taken.get() || owners.human(browserKey.userId()) || since == null
            || !tabs.screenSince(browserKey).equals(Optional.of(since));
        try (BrowserUsageHandle held = driver.agentHold(browserKey, tab);
            BrowserUsageHandle watched = holds.watch(browser.browser().id(), () -> {
                if (taken.compareAndSet(false, true)) {
                    background.start("payment-identity-stop", () -> stop(container, actId));
                }
            })) {
            PaymentIdentityOutcome outcome = driver.onService(browserKey, target -> requestPayment(target, tab, document, actId, request, agree, agreeing, human, opening, sent))
                .orElseGet(() -> sent.get() ? PaymentIdentityOutcome.UNSURE : PaymentIdentityOutcome.UNREADABLE);
            return sent.get() && taken.get() ? PaymentIdentityOutcome.UNSURE : outcome;
        } catch (RuntimeException ex) {
            log.info("payment identity request failed sent={} kind={}", sent.get(), ex.getClass().getSimpleName());
            return sent.get() ? PaymentIdentityOutcome.UNSURE : PaymentIdentityOutcome.UNREADABLE;
        }
    }


    private void stop(Target target, String actId) {
        try {
            if (!(screenLink.stop(target, actId) instanceof BrowserScreenLink.Done<Void>)) {
                log.warn("payment identity stop was not delivered");
            }
        } catch (RuntimeException ex) {
            log.warn("payment identity stop failed kind={}", ex.getClass().getSimpleName());
        }
    }


    private PaymentIdentityOutcome requestPayment(Target target, String tab, String document, String actId, SimpleAuthRequest request, List<String> agree,
        Consumer<List<String>> agreeing, BooleanSupplier human,
        Supplier<Optional<SimpleAuthValues>> opening, AtomicBoolean sent) {
        List<String> refs = new ArrayList<>(request.fields().stream().map(SimpleAuthRequest.Field::ref).toList());
        refs.addAll(agree);
        refs.add(request.submit());
        if (request.fields().isEmpty() || new HashSet<>(refs).size() != refs.size()) {
            return PaymentIdentityOutcome.INVALID;
        }
        LoginServiceScreen screen = work(target, tab, refs, refs);
        LoginScreenDigest digest = screen.digest();
        if (digest.timeOrigin() <= 0 || digest.timeOrigin() != Double.parseDouble(document)) {
            return PaymentIdentityOutcome.UNREADABLE;
        }
        String site = LoginSites.site(digest.host()).orElse("");
        if (!digest.https() || site.isEmpty() || BrowserTabControl.nonPublicAddress(digest.url())) {
            return PaymentIdentityOutcome.UNFIT;
        }
        Map<String, LoginScreenDigest.Element> found = new LinkedHashMap<>();
        for (String ref : refs) {
            Optional<LoginScreenDigest.Element> element = Optional.ofNullable(screen.refs().get(ref)).flatMap(digest::element)
                .filter(each -> !each.disabled() && screen.pick(each.n()).isPresent());
            if (element.isEmpty()) {
                return PaymentIdentityOutcome.INVALID;
            }
            found.put(ref, element.get());
        }
        LoginScreenDigest.Element submit = found.get(request.submit());
        if (!pressable(submit) || agree.stream().map(found::get).anyMatch(element -> !toggle(element))) {
            return PaymentIdentityOutcome.INVALID;
        }
        if (found.values().stream().anyMatch(element -> element.frame() != submit.frame() || element.tag().equals("select"))) {
            return PaymentIdentityOutcome.UNFIT;
        }
        Optional<SimpleAuthVerdict> refused = refusedFields(request, digest, found, screen.authFields(), site, submit.frame());
        if (refused.isPresent()) {
            return refused.get().kind() == SimpleAuthVerdict.Kind.INVALID ? PaymentIdentityOutcome.INVALID : PaymentIdentityOutcome.UNFIT;
        }
        if (human.getAsBoolean()) {
            return PaymentIdentityOutcome.TAKEN;
        }
        if (!agree.isEmpty()) {
            agreeing.accept(agree.stream().map(found::get).map(LoginScreenDigest.Element::label).toList());
            // 약관을 기록하는 동안 가져갔을 수 있다
            if (human.getAsBoolean()) {
                return PaymentIdentityOutcome.TAKEN;
            }
        }
        Optional<SimpleAuthValues> values = opening.get();
        if (values.isEmpty()) {
            return PaymentIdentityOutcome.NO_IDENTITY;
        }
        LoginElementPick button = screen.pick(submit.n()).orElseThrow();
        Map<String, char[]> filled = new LinkedHashMap<>();
        try {
            List<Map<String, Object>> fields = new ArrayList<>();
            for (SimpleAuthRequest.Field field : request.fields()) {
                Map<String, Object> each = new HashMap<>(screen.pick(found.get(field.ref()).n()).orElseThrow().request());
                each.put("kind", field.kind());
                fields.add(each);
                filled.put(field.kind(), LoginFill.chars(values.get().get(field.kind()).orElseThrow()));
            }
            if (human.getAsBoolean()) {
                return PaymentIdentityOutcome.TAKEN;
            }
            // 값을 다 채우면 스스로 요청하는 사이트는 요청이 갔어도 page_changed 로 답할 수 있다. code 로 나누지 않고 보낸 뒤의 실패는 모두 모른다고 본다
            sent.set(true);
            Map<String, Object> body = new HashMap<>(Map.of("tabId", tab, "purpose", "payment", "site", LoginReads.site(digest.host()), "host", digest.host(),
                "documents", screen.documents(), "frameId", button.frameId(), "submit", button.request(), "fields", fields, "values", filled));
            // 멈춤은 이 번호로 온다. 서비스는 약관을 켜기 전과 글자마다, 요청 단추를 누르기 직전에 이것을 본다
            body.put("actId", actId);
            if (!agree.isEmpty()) {
                body.put("agree", agree.stream().map(ref -> screen.pick(found.get(ref).n()).orElseThrow().request()).toList());
            }
            JsonNode answer = service.call(target, BrowserLoginLink.Action.AUTH, body);
            return answer.path("submitted").asBoolean(false) ? PaymentIdentityOutcome.REQUESTED : PaymentIdentityOutcome.UNSURE;
        } finally {
            filled.values().forEach(chars -> Arrays.fill(chars, '\0'));
            values.get().wipe();
        }
    }


    /** 요청이 갔는지 모르는 문서다. 보내기 직전에 읽은 문서를 기준으로 삼아, 그 뒤 화면이 넘어갔는지 본다. */
    private static SimpleAuthRequested unsure(LoginServiceScreen screen, String frameId) {
        JsonNode document = screen.documents().valueStream().filter(doc -> frameId.equals(doc.path("id").asString(""))).findFirst().orElseThrow();
        return new SimpleAuthRequested(document.path("timeOrigin").asDouble(), LoginScreenDigest.pathOnly(document.path("url").asString("")), frameId, true);
    }


    /** 앱을 누르기 전에는 보이지 않는 요소다. 서비스가 서명으로 다시 찾아 번호와 고정 번호를 바꾼다. 번호는 다른 요소와 겹치지 않는 자리 번호다. */
    private static Map<String, Object> unseen(SimpleAuthPlan.Target target, int slot) {
        return Map.of("n", UNSEEN + slot, "signature", target.signature(), "identity", String.format("00000000-0000-4000-8000-%012d", slot));
    }


    /** 요청 뒤의 인증 탭을 본다. 칸과 요청 단추가 모두 사라지고 문서나 주소가 바뀌었으면 끝이다(스펙 DECISION92). */
    public SimpleAuthWatch watch(BrowserKey browserKey, LoginTab tab, SimpleAuthPlan plan, SimpleAuthRequested requested) {
        return driver.onService(browserKey, target -> {
            LoginServiceScreen screen;
            try {
                screen = read(target, tab, plan);
            } catch (BrowserLoginLink.Refused refused) {
                // 다른 호스트로 옮겨 가 판정 때의 호스트로 읽지 못한다. 창이 남아 https 이고 주소가 바뀌었으면 끝이다
                return moved(target, tab, requested);
            }
            boolean left = plan.fields().stream().anyMatch(field -> pick(screen, field.target()).isPresent()) || pick(screen, plan.submit()).isPresent();
            LoginScreenDigest digest = screen.digest();
            boolean moved = screen.documents().valueStream().filter(doc -> requested.frameId().equals(doc.path("id").asString("")))
                .noneMatch(doc -> doc.path("timeOrigin").asDouble() == requested.origin()
                    && LoginScreenDigest.pathOnly(doc.path("url").asString("")).equals(requested.url()));
            return !left && moved && digest.https() ? SimpleAuthWatch.DONE : SimpleAuthWatch.WAITING;
        }).orElse(SimpleAuthWatch.UNREAD);
    }


    /**
     * 요청 단추를 누른 뒤의 인증 탭 요약이다. 다른 호스트로 옮겨 갔어도 읽는다. 사이트가 띄웠다 닫힌 알림 창의 글을 창 글로 더한다. 요청이 나갔는지 판단하는 데만 쓴다.
     *
     * @param again 두 번째 읽기인가. 사이트가 화면을 바꿀 틈을 두고 읽는다
     * @return 읽지 못했으면 빈 값이다. 던지지 않는다
     */
    public Optional<LoginScreenDigest> after(BrowserKey browserKey, LoginTab tab, SimpleAuthRequested requested, boolean again) {
        if (again) {
            BrowserLoginDriver.sleep(AGAIN);
        }
        try {
            return driver.onService(browserKey, target -> {
                String host = reads.top(target, tab.tab(), "login", BrowserScreenLink.LOGIN).host();
                return reads.readAt(target, tab.tab(), "auth", host, List.of(), List.of(), BrowserScreenLink.LOGIN).digest().withDialog(requested.alert());
            });
        } catch (RuntimeException ex) {
            log.info("simple auth screen after request unread cause={}", FailureCause.trace(ex));
            return Optional.empty();
        }
    }


    private SimpleAuthWatch moved(Target target, LoginTab tab, SimpleAuthRequested requested) {
        for (JsonNode each : service.call(target, BrowserLoginLink.Action.TABS, Map.of("tabId", tab.tab(), "purpose", "auth")).path("tabs")) {
            if (tab.tab().equals(each.path("id").asString(""))) {
                String url = each.path("url").asString("");
                return BrowserLoginDriver.https(url) && !LoginScreenDigest.pathOnly(url).equals(requested.url()) ? SimpleAuthWatch.DONE
                    : SimpleAuthWatch.WAITING;
            }
        }
        return SimpleAuthWatch.GONE;
    }


    /**
     * 인증 창의 비밀 칸과 고를 칸, 판정의 글자 칸을 비우고({@code login.clear}) 창을 닫은 뒤 닫힌 것을 확인했는지 돌려준다. 던지지 않는다. 잠금은 부르는 쪽이
     * 놓는다.
     */
    public boolean clearAndClose(BrowserKey browserKey, LoginTab tab) {
        try {
            driver.onService(browserKey, target -> {
                String host = reads.top(target, tab.tab(), "login", BrowserScreenLink.LOGIN).host();
                LoginServiceScreen screen = reads.readAt(target, tab.tab(), "auth", host, List.of(), List.of(), BrowserScreenLink.LOGIN);
                return service.call(target, BrowserLoginLink.Action.CLEAR, Map.of("tabId", tab.tab(), "purpose", "auth", "site", LoginReads.site(host),
                    "host", host, "documents", screen.documents(), "frameId", screen.documents().path(0).path("id").asString("")));
            });
        } catch (RuntimeException ex) {
            log.debug("simple auth tab clear failed cause={}", FailureCause.trace(ex));
        }
        return driver.close(browserKey, tab.tab(), Set.of());
    }


    /**
     * 끝난 인증 탭을 일반 탭으로 바꿔 비서가 그 탭에서 다음 간편인증도 요청할 수 있게 한다({@code login.release}). 서비스가 값을 넣은 문서를 떠난 것을 확인했을 때만
     * 바꾸고(넣은 기록이 없으면 남은 값이 없는지 본다), 확인하지 못하면 전용 탭으로 남긴다. 던지지 않는다. 잠금은 부르는 쪽이 놓는다.
     */
    public void backToWork(BrowserKey browserKey, LoginTab tab) {
        try {
            driver.onService(browserKey, target -> service.call(target, BrowserLoginLink.Action.RELEASE, Map.of("tabId", tab.tab(), "purpose", "auth")));
        } catch (RuntimeException ex) {
            log.info("simple auth tab stays dedicated cause={}", FailureCause.trace(ex));
        }
    }


    /** 인증 창을 판정 때의 호스트로 읽는다. 최상위와 출처가 같은 문서만 읽는다. */
    private LoginServiceScreen read(Target target, LoginTab tab, SimpleAuthPlan plan) {
        return reads.readAt(target, tab.tab(), "auth", plan.host(), List.of(), List.of(), BrowserScreenLink.LOGIN);
    }


    /** 값을 넣어도 되는 화면인가. {@code https} 최상위이고 공개 웹 주소이며 판정 때와 같은 호스트다. */
    private static boolean allowed(LoginScreenDigest digest, SimpleAuthPlan plan) {
        return digest.https() && !BrowserTabControl.nonPublicAddress(digest.url()) && digest.host().equals(plan.host());
    }


    /** 서비스 서명이 하나만 맞고 쓸 수 있는 요소다. */
    private static Optional<LoginElementPick> pick(LoginServiceScreen screen, SimpleAuthPlan.Target target) {
        return screen.bySignature(target.signature()).filter(n -> screen.digest().element(n).filter(element -> !element.disabled()).isPresent())
            .flatMap(screen::pick);
    }
}
