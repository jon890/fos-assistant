package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.browser.login.application.dto.LoginElementPick;
import com.bifos.assistant.browser.login.application.dto.LoginServiceScreen;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequest;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequested;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthToggle;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthVerdict;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.shared.error.FailureCause;
import com.bifos.assistant.shared.util.Sha256;
import java.nio.CharBuffer;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * 간편인증 카드의 화면 일이다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」).
 *
 * <p>비서가 적은 요소를 멈춘 탭에서 브라우저 서비스로 읽어 카드로 받을 수 있는지 판정하고, 로그인 잠금 아래 그 탭에서 서비스의 간편인증 요청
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
    /** 브라우저 서비스가 받는 선택지의 수와 글자 수 상한이다(browser/service/login/login-request.ts). */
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
    private final LoginReads reads;
    private final BrowserLoginLink service;


    /**
     * 비서가 적은 요소로 카드를 낼 수 있는지 본다. 칸은 글자 칸이나 고를 칸, 앱과 단추는 누를 수 있는 요소여야 하고, 비밀번호 칸은 주민등록번호 뒷자리로만
     * 받는다. 간편인증 범위에 목록에 없는 보이는 글자 칸이 있으면 원격 화면이다.
     */
    public SimpleAuthVerdict judge(BrowserKey browserKey, String tab, SimpleAuthRequest request) {
        return driver.onService(browserKey, target -> judge(target, tab, request))
            .orElseGet(() -> SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.UNREADABLE, ""));
    }


    /** 멈춘 작업 탭을 읽는다. 최상위 호스트를 먼저 읽고 그 호스트로 요소 번호와 간편인증 범위를 함께 읽는다. */
    private LoginServiceScreen work(Target target, String tab, List<String> refs, List<String> authRefs) {
        String host = reads.top(target, tab, "work", BrowserScreenLink.LOGIN).host();
        return reads.readAt(target, tab, "work", host, refs, authRefs, BrowserScreenLink.LOGIN);
    }


    private SimpleAuthVerdict judge(Target target, String tab, SimpleAuthRequest request) {
        List<String> refs = new ArrayList<>(request.apps());
        for (SimpleAuthRequest.Field field : request.fields()) {
            if (field.ref() != null) {
                refs.add(field.ref());
            } else if (field.gender() != null) {
                refs.add(field.gender().male());
                refs.add(field.gender().female());
            }
        }
        List<String> authRefs = new ArrayList<>(refs);
        refs.add(request.submit());
        // 서비스는 값을 넣기 직전에 요청 단추까지 담는 범위의 칸을 본다. 카드를 띄우기 전에도 같은 범위를 본다
        authRefs.add(request.submit());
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
        if (new HashSet<>(refs).size() != refs.size() || request.apps().isEmpty() || request.chosen() != null && !request.apps().contains(request.chosen())) {
            return SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.INVALID, site);
        }
        // 앱, 칸, 요청 단추는 한 문서에 있어야 서비스가 한 문서에서 다시 찾는다
        Set<Integer> frames = found.values().stream().map(LoginScreenDigest.Element::frame).collect(Collectors.toSet());
        if (frames.size() != 1) {
            return new SimpleAuthVerdict(SimpleAuthVerdict.Kind.UNSUPPORTED, null, site, "split_frames");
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
        if (!pressable(submit)) {
            return SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.INVALID, site);
        }
        Optional<SimpleAuthVerdict> refused = refusedFields(request, screen, found, site, frame);
        if (refused.isPresent()) {
            return refused.get();
        }
        List<LoginScreenDigest.Element> toggles = toggles(digest, found, screen, frame);
        Map<String, LoginScreenDigest.Element> byId = new LinkedHashMap<>();
        toggles.forEach(element -> byId.put(toggleId(screen, element), element));
        if (byId.size() != toggles.size() || toggles.size() > MAX_TOGGLES) {
            // 서명이 같은 칸이 둘이면 비서가 고른 칸을 하나로 정하지 못한다
            return new SimpleAuthVerdict(SimpleAuthVerdict.Kind.UNSUPPORTED, null, site, "ambiguous_agree");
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
            if (SimpleAuthValues.GENDER.equals(field.kind())) {
                fields.add(genderField(field, screen, found));
                continue;
            }
            LoginScreenDigest.Element element = found.get(field.ref());
            List<String> choices = screen.options().getOrDefault(element.n(), List.of());
            if (element.tag().equals("select") && !choosable(choices)) {
                // 고를 것이 없거나 같은 글의 선택지가 둘이면 카드가 고른 글로 하나를 정하지 못한다. 서비스가 받지 않는 선택지도 누른 뒤 실패하게 두지 않는다
                return new SimpleAuthVerdict(SimpleAuthVerdict.Kind.UNSUPPORTED, null, site, "ambiguous_options");
            }
            SimpleAuthPlan.Field planned = new SimpleAuthPlan.Field(field.kind(), target(screen, element), element.tag().equals("select") ? choices : List.of(),
                field.digits());
            if (SimpleAuthPlan.PHONE_PREFIX.equals(field.kind())) {
                prefix = planned;
            } else {
                fields.add(planned);
            }
        }
        SimpleAuthPlan plan = new SimpleAuthPlan(digest.host(), apps, fields, target(screen, submit),
            request.chosen() == null ? null : target(screen, found.get(request.chosen())), prefix,
            agreed.stream().distinct().map(id -> target(screen, byId.get(id))).toList());
        return new SimpleAuthVerdict(SimpleAuthVerdict.Kind.CARD, plan, site, null);
    }


    private static SimpleAuthPlan.Field genderField(SimpleAuthRequest.Field field, LoginServiceScreen screen,
        Map<String, LoginScreenDigest.Element> found) {
        SimpleAuthRequest.GenderOptions gender = field.gender();
        if (field.ref() == null) {
            SimpleAuthPlan.Target male = target(screen, found.get(gender.male()));
            SimpleAuthPlan.Target female = target(screen, found.get(gender.female()));
            return new SimpleAuthPlan.Field(field.kind(), male, List.of(), null, new SimpleAuthPlan.GenderOptions(male, female));
        }
        LoginScreenDigest.Element select = found.get(field.ref());
        SimpleAuthPlan.GenderOptions options = new SimpleAuthPlan.GenderOptions(
            new SimpleAuthPlan.Target(null, gender.male()), new SimpleAuthPlan.Target(null, gender.female()));
        return new SimpleAuthPlan.Field(field.kind(), target(screen, select), screen.options().get(select.n()), null, options);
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
    private static Optional<SimpleAuthVerdict> refusedFields(SimpleAuthRequest request, LoginServiceScreen screen,
        Map<String, LoginScreenDigest.Element> found, String site, int frame) {
        LoginScreenDigest digest = screen.digest();
        Set<Integer> scope = screen.authFields();
        Set<String> kinds = new HashSet<>();
        Set<Integer> listed = new HashSet<>();
        for (SimpleAuthRequest.Field field : request.fields()) {
            if (!SimpleAuthValues.FIELD_KINDS.contains(field.kind()) || !kinds.add(field.kind())) {
                return Optional.of(SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.INVALID, site));
            }
            if (SimpleAuthValues.GENDER.equals(field.kind())) {
                if (genderWithheld(field, found)) {
                    return Optional.of(new SimpleAuthVerdict(SimpleAuthVerdict.Kind.UNSUPPORTED, null, site, SimpleAuthVerdict.GENDER_CHOICES_HIDDEN));
                }
                SimpleAuthVerdict.Kind kind = genderKind(field, found, scope, screen);
                if (kind == SimpleAuthVerdict.Kind.UNSUPPORTED) {
                    return Optional.of(new SimpleAuthVerdict(kind, null, site, SimpleAuthVerdict.GENDER_CONTROL_UNSUPPORTED));
                }
                if (kind == SimpleAuthVerdict.Kind.INVALID) {
                    return Optional.of(SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.INVALID, site));
                }
                if (field.ref() == null) {
                    listed.add(found.get(field.gender().male()).n());
                    listed.add(found.get(field.gender().female()).n());
                } else {
                    listed.add(found.get(field.ref()).n());
                }
                continue;
            }
            LoginScreenDigest.Element element = found.get(field.ref());
            boolean select = element.tag().equals("select");
            boolean text = element.tag().equals("input") && TEXT_TYPES.contains(element.type());
            boolean prefix = SimpleAuthPlan.PHONE_PREFIX.equals(field.kind());
            if (prefix && !select) {
                return Optional.of(SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.INVALID, site));
            }
            if (!select && !text && !element.password()) {
                return Optional.of(SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.INVALID, site));
            }
            if (element.password() && !SimpleAuthValues.SECRET.equals(field.kind())) {
                // 비밀 칸은 주민등록번호 뒷자리로만 받는다. 모델이 다른 종류로 적었으면 사람이 화면에서 한다
                return Optional.of(new SimpleAuthVerdict(SimpleAuthVerdict.Kind.UNSUPPORTED, null, site, "unexpected_password"));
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
            return Optional.of(new SimpleAuthVerdict(SimpleAuthVerdict.Kind.UNSUPPORTED, null, site, "incomplete_fields"));
        }
        // 서비스는 넣기 직전에 이 범위의 값 칸이 모두 요청에 있는지 본다(login-fill.ts 의 checkAuth). 꺼진 칸도 세므로 여기서도 센다
        List<LoginScreenDigest.Element> left = digest.elements().stream()
            .filter(element -> element.frame() == frame && !listed.contains(element.n()) && scope.contains(element.n())).toList();
        Optional<SimpleAuthVerdict> text = left.stream()
            .filter(element -> element.tag().equals("textarea") || (element.tag().equals("input") && OTHER_TEXT_TYPES.contains(element.type())))
            .findFirst().map(element -> new SimpleAuthVerdict(SimpleAuthVerdict.Kind.UNSUPPORTED, null, site, unlisted(element)));
        List<LoginScreenDigest.Element> selects = left.stream().filter(element -> element.tag().equals("select")).toList();
        if (text.isPresent() || selects.isEmpty()) {
            return text;
        }
        if (selects.stream().anyMatch(LoginScreenDigest.Element::disabled)) {
            // 꺼진 칸은 비서가 더해도 받지 못한다. 앞 단계를 마쳐야 켜지는 칸일 수 있어 사람이 화면에서 한다
            return Optional.of(new SimpleAuthVerdict(SimpleAuthVerdict.Kind.UNSUPPORTED, null, site, "disabled_select"));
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


    private static boolean genderWithheld(SimpleAuthRequest.Field field, Map<String, LoginScreenDigest.Element> found) {
        if (field.ref() != null) {
            return "가린 선택지".equals(found.get(field.ref()).label());
        }
        return field.gender() != null && ("가린 선택지".equals(found.get(field.gender().male()).label())
            || "가린 선택지".equals(found.get(field.gender().female()).label()));
    }


    /** 두 선택지 모두를 저장한 값을 읽기 전에 확인한다. 같은 칸이나 표기가 두 번 나오면 고르지 않는다. */
    private static SimpleAuthVerdict.Kind genderKind(SimpleAuthRequest.Field field, Map<String, LoginScreenDigest.Element> found, Set<Integer> scope,
        LoginServiceScreen screen) {
        SimpleAuthRequest.GenderOptions gender = field.gender();
        if (gender == null || gender.male().equals(gender.female())) {
            return SimpleAuthVerdict.Kind.INVALID;
        }
        if (field.ref() != null) {
            LoginScreenDigest.Element select = found.get(field.ref());
            List<String> choices = screen.options().getOrDefault(select.n(), List.of());
            if (!scope.contains(select.n()) || !select.tag().equals("select") || !choosable(choices)
                || !choices.containsAll(List.of(gender.male(), gender.female()))) {
                return SimpleAuthVerdict.Kind.INVALID;
            }
            return choices.size() == 2 ? SimpleAuthVerdict.Kind.CARD : SimpleAuthVerdict.Kind.UNSUPPORTED;
        }
        LoginScreenDigest.Element male = found.get(gender.male());
        LoginScreenDigest.Element female = found.get(gender.female());
        if (!scope.contains(male.n()) || !scope.contains(female.n())
            || male.label().isBlank() || female.label().isBlank() || male.label().equals(female.label())
            || male.form() != female.form() || radio(male) != radio(female)
            || (male.type().equals("radio") && (!female.type().equals("radio") || male.name().isEmpty() || !male.name().equals(female.name())))
            || target(screen, male).signature().equals(target(screen, female).signature())) {
            return SimpleAuthVerdict.Kind.INVALID;
        }
        if (genderControl(male) && genderControl(female)) {
            return SimpleAuthVerdict.Kind.CARD;
        }
        return genderButtonCandidate(male) && genderButtonCandidate(female) ? SimpleAuthVerdict.Kind.UNSUPPORTED : SimpleAuthVerdict.Kind.INVALID;
    }


    private static boolean genderButtonCandidate(LoginScreenDigest.Element element) {
        return genderControl(element) || element.tag().equals("a") || (element.tag().equals("button") && element.type().isEmpty());
    }


    private static boolean radio(LoginScreenDigest.Element element) {
        return "radio".equals(element.type()) || "radio".equals(element.role());
    }


    private static boolean genderControl(LoginScreenDigest.Element element) {
        return switch (element.tag()) {
            case "input" -> Set.of("radio", "button").contains(element.type());
            case "button" -> element.type().equals("button");
            case "a", "select", "textarea" -> false;
            default -> Set.of("radio", "button", "option").contains(element.role());
        };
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
        if (appPick.isEmpty()) {
            log.info("simple auth request stopped stage=app");
            return Optional.empty();
        }
        String frameId = appPick.get().frameId();
        Map<String, Object> request = new HashMap<>();
        request.put("tabId", tab.tab());
        request.put("purpose", "auth");
        request.put("site", LoginReads.site(plan.host()));
        request.put("host", plan.host());
        request.put("documents", screen.documents());
        request.put("frameId", frameId);
        request.put("app", appPick.get().request());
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
            char[] value = LoginFill.chars(values.get(field.kind()).orElseThrow());
            if (field.gender() != null) {
                if (field.select()) {
                    boolean male = CharBuffer.wrap(value).compareTo(CharBuffer.wrap("MALE")) == 0;
                    Arrays.fill(value, '\0');
                    value = (male ? field.gender().male() : field.gender().female()).label().toCharArray();
                } else {
                    SimpleAuthPlan.Target alternate = field.gender().female();
                    int alternateSlot = slot++;
                    each.put("alternate", pick(screen, alternate).map(LoginElementPick::request).orElseGet(() -> unseen(alternate, alternateSlot)));
                }
            }
            fields.add(each);
            sent.put(field.kind(), value);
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
                return Optional.of(unsure(screen, frameId).withKeptRadios(plan.radios()));
            }
            Set<String> kept = answer.path("kept_radios").valueStream().map(id -> id.asString("")).collect(Collectors.toSet());
            return Optional.of(new SimpleAuthRequested(answer.path("timeOrigin").asDouble(), LoginScreenDigest.pathOnly(answer.path("url").asString()),
                frameId, false, answer.path("alert").asString(null)).withKeptRadios(plan.radios().stream().filter(radio -> kept.contains(radio.id())).toList()));
        } catch (BrowserLoginLink.Refused refused) {
            log.info("simple auth request refused code={}", refused.code());
            // 시간 초과는 누른 뒤일 수 있다. 다시 요청하지 않게 모름으로 둔다
            return "timeout".equals(refused.code()) ? Optional.of(unsure(screen, frameId).withKeptRadios(plan.radios())) : Optional.empty();
        } catch (RuntimeException ex) {
            log.warn("simple auth reply lost cause={}", FailureCause.trace(ex));
            return Optional.of(unsure(screen, frameId).withKeptRadios(plan.radios()));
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


    /** 요청이 갔는지 모르는 문서다. 보내기 직전에 읽은 문서를 기준으로 삼아, 그 뒤 화면이 넘어갔는지 본다. */
    private static SimpleAuthRequested unsure(LoginServiceScreen screen, String frameId) {
        JsonNode document = screen.documents().valueStream().filter(doc -> frameId.equals(doc.path("id").asString(""))).findFirst().orElseThrow();
        return new SimpleAuthRequested(document.path("timeOrigin").asDouble(), LoginScreenDigest.pathOnly(document.path("url").asString("")), frameId, true);
    }


    /** 앱을 누르기 전에는 보이지 않는 요소다. 서비스가 서명으로 다시 찾아 번호와 고정 번호를 바꾼다. 번호는 다른 요소와 겹치지 않는 자리 번호다. */
    private static Map<String, Object> unseen(SimpleAuthPlan.Target target, int slot) {
        return Map.of("n", UNSEEN + slot, "signature", target.signature(), "identity", String.format("00000000-0000-4000-8000-%012d", slot));
    }


    /**
     * 요청 단추를 누른 뒤의 인증 탭 요약이다. 지문으로 화면이 바뀌었는지도 본다. 다른 호스트로 옮겨 갔어도 읽는다. 사이트가 띄웠다 닫힌 알림 창의 글을 창 글로 더한다.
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
                String host = reads.top(target, tab.tab(), "work", BrowserScreenLink.LOGIN).host();
                return reads.readAt(target, tab.tab(), "auth", host, List.of(), List.of(), BrowserScreenLink.LOGIN).digest().withDialog(requested.alert());
            });
        } catch (RuntimeException ex) {
            log.info("simple auth screen after request unread cause={}", FailureCause.trace(ex));
            return Optional.empty();
        }
    }


    /**
     * 인증 창의 비밀 칸과 고를 칸, 판정의 글자 칸을 비우고({@code login.clear}) 창을 닫은 뒤 닫힌 것을 확인했는지 돌려준다. 던지지 않는다. 잠금은 부르는 쪽이
     * 놓는다.
     */
    public boolean clearAndClose(BrowserKey browserKey, LoginTab tab) {
        try {
            driver.onService(browserKey, target -> {
                String host = reads.top(target, tab.tab(), "work", BrowserScreenLink.LOGIN).host();
                LoginServiceScreen screen = reads.readAt(target, tab.tab(), "auth", host, List.of(), List.of(), BrowserScreenLink.LOGIN);
                return service.call(target, BrowserLoginLink.Action.CLEAR, Map.of("tabId", tab.tab(), "purpose", "auth", "site", LoginReads.site(host),
                    "host", host, "documents", screen.documents(), "frameId", screen.documents().path(0).path("id").asString("")));
            });
        } catch (RuntimeException ex) {
            log.debug("simple auth tab clear failed cause={}", FailureCause.trace(ex));
        }
        return driver.closeWork(browserKey, tab.tab());
    }


    /**
     * 본인 정보는 새로 연 문서에만 넣는다(assistant-login 설계). 그 탭의 주소를 새 창으로 열어 비서의 작업 창으로 돌려준다. 던지지 않는다.
     *
     * @return 새 창의 탭. 열지 못했으면 빈 값이다
     */
    public Optional<String> reopen(BrowserKey browserKey, String stuckTab) {
        return driver.open(browserKey, stuckTab).flatMap(opened -> {
            try {
                Optional<String> released = driver.onService(browserKey,
                    target -> service.call(target, BrowserLoginLink.Action.RELEASE, Map.of("tabId", opened.tab(), "purpose", "login"))).map(answer -> opened.tab());
                if (released.isEmpty()) {
                    // 열자마자 팝업을 띄운 화면은 서비스가 돌리지 않는다. 남기면 지금 화면이 전용 창이라 비서가 다시 부탁해도 읽지 못한다
                    log.warn("simple auth window stays dedicated");
                    driver.close(browserKey, opened.tab(), Set.of());
                }
                return released;
            } finally {
                opened.release().close();
            }
        });
    }


    /** 비서가 준비한 작업 창에 로그인 잠금을 잡는다. 브라우저가 없으면 빈 값이다. */
    public Optional<LoginTab> adopt(BrowserKey browserKey, String tab, String host) {
        return driver.adopt(browserKey, tab, host);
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
