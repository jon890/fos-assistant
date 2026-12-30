package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.BrowserAgentTabs;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.BrowserWorkPages;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.BrowserLoginLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink;
import com.bifos.assistant.browser.domain.BrowserScreenLink.Target;
import com.bifos.assistant.shared.error.FailureCause;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.LoginElementPick;
import com.bifos.assistant.browser.login.application.dto.LoginServiceScreen;
import com.bifos.assistant.browser.login.application.dto.LoginTopRead;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.KeepPress;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.TabReopen;
import com.bifos.assistant.browser.login.domain.SiteDisplayCandidate;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Optional;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import java.util.function.Function;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

/**
 * 로그인 카드의 값을 사이트 로그인 칸에 넣는 운전기다(docs/features/browser/in-chat-login/design.md 의 「PR1 로그인 탭과 잠금」, 「PR1 카드 API」).
 *
 * <p>값은 멈춘 탭이 아니라 로그인 잠금 아래 Control Plane 이 새로 연 로그인 탭에만 넣는다(설계 DECISION5). 넣기 직전에 판정 식을 다시 돌려
 * {@code https} 최상위이고 로그인 호스트 그대로이며 공개 웹 주소인지 본다(스펙 REQ8). 값은 바이트로 받고 CDP 글자 넣기의 인자를
 * 만들 때만 글로 바꾼다. 예외 메시지와 로그에 값, 주소, 화면 글을 넣지 않는다. 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrowserLoginDriver {

    /** 로그인 흐름이 읽거나 되돌리는 작업 탭의 용도다. 브라우저 서비스가 전용 로그인 창과 구분한다. */
    private static final String WORK = "work";

    private final BrowserTabControl tabs;
    private final BrowserLoginHold loginHold;
    private final BrowserUsage usage;
    private final BrowserAgentTabs agentTabs;
    private final BrowserWorkPages workPages;
    private final LoginReads reads;
    private final BrowserLoginLink service;
    private final SiteDisplayRefresh siteDisplays;
    /** 닫지 않은 브라우저 확인 창이 떠 있는 로그인 탭이다. 화면 안정 기다림이 그 탭을 더 읽지 않는다. 로그인 탭의 확인 창 받기가 적는다. */
    private final Set<String> dialogTabs = ConcurrentHashMap.newKeySet();
    /** 판단이 로그인 화면으로 본 호스트의 공개 확인이다. 같은 호스트에서 진행 중인 확인은 한 번만 둔다. */
    private final Map<String, CompletableFuture<?>> judgedDisplays = new ConcurrentHashMap<>();
    /** 기다리는 시간이다. 테스트가 줄인다. */
    private volatile Timing timing = Timing.DEFAULT;


    /** 판정 간격, 바뀐 화면이 이어져야 하는 시간(제출 뒤 로그인 칸이 사라진 화면은 {@code settled}), 제출 뒤나 탭을 연 뒤 기다리는 상한이다. */
    private record Timing(Duration poll, Duration stable, Duration settled, Duration limit) {
        static final Timing DEFAULT = new Timing(Duration.ofMillis(500), Duration.ofSeconds(1), Duration.ofSeconds(3), Duration.ofSeconds(15));
    }


    /** 기다리는 시간을 바꾼다. 테스트가 쓴다. */
    void timing(Duration poll, Duration stable, Duration settled, Duration limit) {
        this.timing = new Timing(poll, stable, settled, limit);
    }


    /** 판단의 유지 요소와 그 문서다. */
    private record KeepTarget(LoginScreenDigest.Doc doc, LoginScreenDigest.Element element) {
    }


    /**
     * 판단이 고른 유지 선택이나 유지 질문 단추를 경계를 모두 지날 때만 누른다(login-keep 설계 「켜고 누르는 경계」, 「유지 누르기의 확인 창」 의 서버 길).
     * 값을 넣는 탭({@link LoginEntry#working()})을 브라우저 서비스로 읽고 {@code login.keep} 을 보낸다. 흐름 조건(그 단계에서 누를 때인지)은 부르는 쪽이 본다.
     * 한 문서의 한 요소는 한 번만 누른다. 서비스가 누르기 직전 요소를 다시 보고, 이미 켜져 있으면 누르지 않으며, 켠 선택에는 원격 화면의 제출 감지가
     * 읽을 표시를 남긴다. 누르는 동안은 진행 기록에 누르는 중 표시를 둔다. 카드 흐름의 창 받기가 그 사이 뜬 창을 사이트 거부 글로 적지 않게 하려는 것이다.
     * 서비스가 거절하거나 읽기가 실패하면 켜지 않은 것이다.
     *
     * @param dialog 유지 질문({@code keep_ask}) 단추면 참이다. 체크 상자가 아니라 단추로 찾아 누른다
     */
    KeepPress keep(LoginEntry entry, JudgeSlot.Result judged, boolean dialog) {
        String tab = entry.working().tab();
        return onService(entry.browserKey, target -> {
            LoginServiceScreen screen = reads.read(target, tab, reads.purpose(entry.browserKey, tab, BrowserScreenLink.LOGIN), List.of(),
                BrowserScreenLink.LOGIN);
            Optional<KeepTarget> found = keepTarget(entry, judged, screen.digest(), dialog);
            Optional<LoginElementPick> pick = found.flatMap(each -> screen.pick(each.element().n()));
            if (pick.isEmpty()) {
                return KeepPress.NONE;
            }
            if (!entry.keepTried.add(screen.digest().timeOrigin() + ":" + found.get().element().n())) {
                return KeepPress.TRIED;
            }
            entry.keeping = true;
            try {
                JsonNode kept = service.call(target, BrowserLoginLink.Action.KEEP, Map.of("tabId", tab, "purpose", "login", "site", entry.workingSite(),
                    "host", screen.digest().host(), "documents", screen.documents(), "frameId", pick.get().frameId(), "target", pick.get().request(),
                    "dialog", dialog));
                if (kept.path("before").asBoolean(false)) {
                    return KeepPress.ALREADY;
                }
                return kept.path("after").asBoolean(false) ? KeepPress.PRESSED : KeepPress.NONE;
            } catch (BrowserLoginLink.Refused refused) {
                log.info("login keep refused code={}", refused.code());
                return KeepPress.NONE;
            } finally {
                entry.keeping = false;
            }
        }).orElse(KeepPress.NONE);
    }


    /**
     * 원격 화면을 넘기기 전에 카드가 보인 판단의 유지 선택을 로그인 탭에서 켠다(login-keep 설계 「원격 화면」). 켜기는 서버 길과 같고, 서비스가 켠 요소에 표시
     * ({@code data-fos-keep})를 남긴다. 창이 뜬 뒤 붙은 연결은 그 창을 받지 못해 원격 화면의 사람에게 보이지 않기 때문이다(설계 DECISION14).
     */
    KeepPress keepBeforeScreen(LoginEntry entry, JudgeSlot.Result shown) {
        return keep(entry, shown, false);
    }


    /**
     * 모델 판단과 상관없이 코드가 보는 유지 누르기 경계다. 지금 화면이 {@code https} 최상위이고 그 줄의 등록 도메인 아래 공개 웹 주소이며, 판단한 화면과 같은
     * 주소이고, 판단의 요소를 지금 화면에서 같은 문서의 같은 서명이나 서명이 하나만 맞는 요소로 찾았으며, 그 요소가 단계에 맞는 모양이고 쓸 수 있을 때만 찾는다.
     * 끼워진 화면 요소는 그 화면도 같은 경계를 지나야 한다.
     */
    private static Optional<KeepTarget> keepTarget(LoginEntry entry, JudgeSlot.Result judged, LoginScreenDigest digest, boolean dialog) {
        LoginJudgment judgment = judged == null ? null : judged.judgment();
        if (judgment == null || judgment.keep() == null || !digest.https() || !LoginSites.belongs(digest.host(), entry.workingSite())
            || BrowserTabControl.nonPublicAddress(digest.url()) || !judged.digest().url().equals(digest.url())) {
            return Optional.empty();
        }
        Optional<LoginScreenDigest.Element> found = LoginFill.find(judged.digest(), digest, judgment.keep())
            .filter(element -> !element.disabled() && (dialog ? element.button() : element.checkbox()));
        if (found.isEmpty()) {
            return Optional.empty();
        }
        LoginScreenDigest.Element element = found.get();
        if (element.frame() != 0 && digest.inner(element.frame()).filter(inner -> inner.https() && LoginSites.belongs(inner.host(), entry.workingSite())
            && !BrowserTabControl.nonPublicAddress(inner.url())).isEmpty()) {
            return Optional.empty();
        }
        return digest.docOf(element).map(doc -> new KeepTarget(doc, element));
    }


    /** 그 탭을 판정 식으로 읽기만 한다. 읽지 못하면 빈 값이다. */
    public Optional<LoginForm> inspect(BrowserKey browserKey, String tab) {
        return onService(browserKey, target -> reads.top(target, tab, reads.purpose(browserKey, tab, BrowserScreenLink.LOGIN), BrowserScreenLink.LOGIN).form());
    }


    /** 판정이 1초 이어진 화면을 읽는다. 시간이 다 되면 마지막에 읽은 화면, 브라우저나 탭이 없으면 빈 값이다. */
    public Optional<LoginForm> settle(BrowserKey browserKey, String tab) {
        return onService(browserKey, target -> await(reader(browserKey, target, tab), tab, LoginForm.Progress.FRESH, Double.NaN, Double.NaN).form());
    }


    /**
     * 로그인 잠금 아래 멈춘 탭의 HTTPS 공개 주소를 새 전용 로그인 창으로 연다(browser-service 설계 「6단계 로그인 값 넣기」 의 {@code login.open}). 공개 웹 주소가
     * 아니면 빈 값이다. 창을 연 응답을 잃으면 같은 열기 표지로 그 창을 찾아 닫는다.
     */
    public Optional<LoginTab> open(BrowserKey browserKey, String stuckTab) {
        RunningBrowser browser = tabs.running(browserKey).orElse(null);
        if (browser == null) {
            return Optional.empty();
        }
        return onService(browserKey, target -> {
            LoginTopRead stuck = reads.top(target, stuckTab, WORK, BrowserScreenLink.LOGIN);
            String url = stuck.tabUrl();
            String site = LoginReads.site(LoginReads.host(url));
            if (!https(url) || BrowserTabControl.nonPublicAddress(url)) {
                return null;
            }
            String sourceHost = WebHosts.host(url);
            AtomicReference<String> loginHost = new AtomicReference<>();
            BrowserUsageHandle hold = loginHold.hold(browserKey, browser.browser().id(),
                each -> loginHost.get() == null || LoginSites.cookieDomain(each, loginHost.get()) || LoginSites.cookieDomain(each, sourceHost));
            String created = null;
            BrowserUsageHandle guard = null;
            try {
                created = create(target, Map.of("tabId", stuckTab, "purpose", WORK, "site", site, "host", LoginReads.host(url), "url", url));
                guard = loginHold.guard(browserKey, created);
                LoginForm form = load(browserKey, target, created, url).form()
                    .orElseThrow(() -> new IllegalStateException("login tab did not load"));
                loginHost.set(form.host());
                // 로그인을 시작하는 지금 작업 주소를 정해 둔다. 멈춘 탭의 로그인 주소와 같으면 작업 주소가 아니다
                String work = workPages.last(browserKey, stuckTab).filter(page -> !page.equals(url)).orElse(null);
                return new LoginTab(created, form.host(), releasing(hold, guard), url, stuckTab, work);
            } catch (RuntimeException ex) {
                log.warn("login tab open failed cause={}", FailureCause.trace(ex));
                if (created != null) {
                    closeOn(target, created);
                }
                releasing(hold, guard).close();
                return null;
            }
        });
    }


    /** 비서의 작업 창에 새 창을 열지 않고 로그인 잠금과 지키기만 잡는다. 브라우저가 없으면 빈 값이다. */
    Optional<LoginTab> adopt(BrowserKey browserKey, String tab, String host) {
        return tabs.running(browserKey).map(browser -> new LoginTab(tab, host, releasing(
            loginHold.hold(browserKey, browser.browser().id(), each -> LoginSites.cookieDomain(each, host)), loginHold.guard(browserKey, tab))));
    }


    /**
     * 기존 판단이 로그인 화면으로 본 탭의 공개 표시를 예약한다. 전용 로그인 창이 아니어도 그 판단이 본 탭이면 읽는다. 로그인 화면이 아니거나 호스트가 사이트의
     * 것이 아니면 빈 값이다. 같은 호스트의 진행 중 확인이 있으면 그 확인을 돌려준다.
     */
    CompletableFuture<?> noteJudgedScreen(BrowserKey browserKey, String tabId, String site, String host, LoginJudgment judgment) {
        if (browserKey == null || tabId == null || host == null || host.isBlank() || !LoginPages.readable(judgment) || !LoginSites.belongs(host, site)) {
            return null;
        }
        CompletableFuture<?> current = judgedDisplays.get(host);
        if (current != null && !current.isDone()) {
            return current;
        }
        CompletableFuture<?> started = siteDisplays.start(site, host, () -> reads.with(browserKey, target -> judgedDisplay(browserKey, target, tabId, site, host)));
        if (started.isDone()) {
            return started;
        }
        judgedDisplays.put(host, started);
        started.whenComplete((done, error) -> judgedDisplays.remove(host, started));
        return started;
    }


    /** 그 호스트에서 아직 끝나지 않은 공개 확인이다. 없으면 빈 값이다. */
    CompletableFuture<?> judgedDisplay(String host) {
        if (host == null) {
            return null;
        }
        CompletableFuture<?> current = judgedDisplays.get(host);
        return current == null || current.isDone() ? null : current;
    }


    /** 판단이 본 탭의 후보를 읽는다. 전용 창이면 {@code login}, 그 판단의 작업 탭이면 {@code work} 다. */
    private SiteDisplayCandidate judgedDisplay(BrowserKey browserKey, Target target, String tabId, String site, String host) {
        String purpose = reads.purpose(browserKey, tabId, BrowserScreenLink.LOGIN);
        JsonNode result = service.call(target, BrowserLoginLink.Action.SITE_DISPLAY,
            Map.of("tabId", tabId, "purpose", purpose, "site", site, "host", host));
        return candidate(result);
    }


    private static SiteDisplayCandidate candidate(JsonNode result) {
        List<String> icons = new ArrayList<>();
        JsonNode values = result.path("iconUrls");
        if (values.isArray()) {
            for (JsonNode value : values) {
                if (value.isString() && value.asString().length() <= 2_048) {
                    icons.add(value.asString());
                    if (icons.size() == 3) {
                        break;
                    }
                }
            }
        }
        String name = result.path("siteName").asString(null);
        if (name != null && name.codePointCount(0, name.length()) > 256) {
            name = null;
        }
        return name == null && icons.isEmpty() ? null : new SiteDisplayCandidate(name, icons);
    }


    /**
     * 전용 빈 창을 만들어 번호를 받는다. 응답을 잃으면 같은 열기 표지로 그 창을 찾아 닫고 던진다. 열기는 다시 보내지 않는다(설계 「종료, 호환과 배포」).
     */
    private String create(Target target, Map<String, String> request) {
        String opening = UUID.randomUUID().toString();
        Map<String, Object> open = new HashMap<>(request);
        open.put("opening", opening);
        try {
            String created = service.call(target, BrowserLoginLink.Action.OPEN, open).path("tabId").asString("");
            if (created.isEmpty()) {
                throw new IllegalStateException("login tab open answered no tab");
            }
            return created;
        } catch (RuntimeException ex) {
            try {
                String lost = service.call(target, BrowserLoginLink.Action.TABS, Map.of("opening", opening)).path("tabId").asString("");
                if (!lost.isEmpty()) {
                    closeOn(target, lost);
                }
            } catch (RuntimeException lookup) {
                log.warn("login tab open lookup failed cause={}", FailureCause.trace(lookup));
            }
            throw ex;
        }
    }


    /**
     * 현재 단계의 칸과 HTTPS 최상위 로그인 호스트가 맞고 허용한 사이트일 때만 값을 넣는다. 제출한 문서가 남으면 칸을 비우고, 결과를 기다리는 동안
     * 원격 화면 입력을 버린다. 카드 로그인은 사람의 조작이라 사람 차지 동안에도 된다(docs/features/browser/browser-lock/design.md 의 DECISION18).
     *
     * @param site 값을 받은 사이트(등록 도메인). 탭의 주소가 아니라 로그인 진행이 정한 것이라, 탭이 다른 사이트의 것이면 넣지 않는다
     */
    Judged fill(BrowserKey browserKey, LoginTab tab, LoginForm.Progress before, LoginValues values, String site) {
        try (BrowserUsageHandle ignored = agentHold(browserKey, tab.tab())) {
            return fillHeld(browserKey, tab, before, values, site);
        }
    }


    /** 그 탭을 에이전트가 쥔 탭으로 두어 원격 화면의 사람 입력을 버린다. 브라우저가 꺼졌으면 아무것도 하지 않는다. */
    public BrowserUsageHandle agentHold(BrowserKey browserKey, String tab) {
        return tabs.running(browserKey).map(browser -> agentTabs.hold(browser.browser().id(), tab)).orElse(() -> {
        });
    }


    /** 카드 단추를 누른 뒤 판정이 바뀌어 그대로 이어질 때까지(상한 안에서) 기다린다. 읽지 못하면 {@link LoginStep#UNKNOWN} 이다. */
    Judged settle(BrowserKey browserKey, LoginTab tab, LoginForm.Progress progress) {
        return onService(browserKey, target -> await(reader(browserKey, target, tab.tab()), tab.tab(), progress, Double.NaN, Double.NaN))
            .orElseGet(() -> new Judged(LoginStep.UNKNOWN, null, progress));
    }


    /**
     * 로그인 탭을 처음 주소로 캐시와 서비스 워커 없이 다시 연다. 열기 요청이 실패했는데 문서가 열기 전과 같거나 열기 전 문서를 읽지 못했으면 다시 연 것으로 보지
     * 않는다. 부르는 쪽이 이전 양식에 값을 다시 내지 않게 하려는 것이다. 그때 탭이 살아 있으면 사이트가 응답하지 않은 것이고, 아니면 열지 못한 것이다.
     */
    TabReopen reopen(BrowserKey browserKey, LoginTab tab) {
        if (tab.startUrl() == null) {
            return TabReopen.FAILED;
        }
        return onService(browserKey, target -> {
            OptionalDouble before = openedAt(browserKey, target, tab.tab());
            Loaded loaded = load(browserKey, target, tab.tab(), tab.startUrl());
            if (loaded.form().isPresent()
                && (loaded.answered() || before.isPresent() && loaded.form().get().timeOrigin() != before.getAsDouble())) {
                return TabReopen.OPENED;
            }
            return !loaded.answered() && alive(target, tab.tab()) ? TabReopen.NO_RESPONSE : TabReopen.FAILED;
        }).orElse(TabReopen.FAILED);
    }


    /** 그 전용 로그인 창이 아직 있는가. 확인하지 못하면 거짓이다. */
    private boolean alive(Target target, String tab) {
        try {
            return listed(target, tab, BrowserScreenLink.LOGIN);
        } catch (RuntimeException ex) {
            log.info("login tab unlisted after reopen cause={}", FailureCause.trace(ex));
            return false;
        }
    }


    /** 그 탭이 서비스의 로그인 탭 목록에 있는가. 읽지 못하면 던진다. */
    private boolean listed(Target target, String tab, String purpose) {
        for (JsonNode each : service.call(target, BrowserLoginLink.Action.TABS, Map.of("tabId", tab, "purpose", purpose)).path("tabs")) {
            if (tab.equals(each.path("id").asString(""))) {
                return true;
            }
        }
        return false;
    }


    /** 그 탭에 지금 열린 문서의 {@code timeOrigin} 이다. 읽지 못하면 빈 값이다. */
    private OptionalDouble openedAt(BrowserKey browserKey, Target target, String tab) {
        try {
            return OptionalDouble.of(reader(browserKey, target, tab).read().timeOrigin());
        } catch (RuntimeException ex) {
            log.info("login tab unreadable before reopen cause={}", FailureCause.trace(ex));
            return OptionalDouble.empty();
        }
    }


    private Judged fillHeld(BrowserKey browserKey, LoginTab tab, LoginForm.Progress before, LoginValues values, String site) {
        return onService(browserKey, target -> {
            LoginServiceScreen screen = reads.read(target, tab.tab(), reads.purpose(browserKey, tab.tab(), BrowserScreenLink.LOGIN), List.of(),
                BrowserScreenLink.LOGIN);
            LoginForm form = screen.form();
            // 값은 로그인 탭 사이트(등록 도메인) 아래 화면에 넣고, 넣은 화면의 호스트를 제출 뒤 판정의 기준으로 삼는다(설계 「PR9 값을 넣는 범위」)
            boolean inSite = LoginSites.belongs(form.host(), site);
            String host = inSite ? form.host() : tab.loginHost();
            LoginForm.Progress progress = progress(browserKey, host, before.submitted(), before.submittedOrigin(), before.filled());
            LoginStep step = form.step(progress);
            List<String> fields = form.screenFields(step);
            Optional<String> refused = fields.isEmpty() ? Optional.of("no_fields_" + step.name().toLowerCase(Locale.ROOT))
                : !Set.copyOf(fields).equals(values.fields()) ? Optional.of("fields_mismatch")
                    : !form.https() ? Optional.of("not_https")
                        : !inSite ? Optional.of("other_site")
                            : BrowserTabControl.nonPublicAddress(form.url()) ? Optional.of("non_public")
                                : form.count("password") > 1 ? Optional.of("field_refused_password_count" + form.count("password"))
                                    : fields.stream().anyMatch(field -> basic(screen, field).isEmpty()) ? Optional.of("field_unpinned") : Optional.empty();
            if (refused.isPresent()) {
                // 값, 주소, 화면 글 없이 까닭의 종류만 남긴다. 판단으로 넣는 길(LoginFill)과 같은 형식이다
                log.warn("login fill skipped reason={} site={}", refused.get(), site);
                return new Judged(step, form, progress);
            }
            Map<String, Object> request = new HashMap<>();
            request.put("tabId", tab.tab());
            request.put("purpose", "login");
            request.put("site", site);
            request.put("host", form.host());
            request.put("documents", screen.documents());
            request.put("frameId", screen.documents().path(0).path("id").asString(""));
            request.put("mode", "basic");
            request.put("submitted", before.submitted().isPresent());
            request.put("submit", basicSubmit(screen, fields.getLast()).map(LoginElementPick::request).orElse(null));
            List<Map<String, Object>> picked = new ArrayList<>();
            Map<String, char[]> sent = new LinkedHashMap<>();
            for (String field : fields) {
                Map<String, Object> each = new HashMap<>(basic(screen, field).orElseThrow().request());
                each.put("kind", field);
                picked.add(each);
                sent.put(field, LoginFill.chars(values.get(field).orElseThrow()));
            }
            request.put("fields", picked);
            request.put("values", sent);
            JsonNode answer;
            try {
                if (!loginHold.guarded(browserKey).contains(tab.tab())) {
                    return new Judged(step, form, progress);
                }
                answer = service.call(target, BrowserLoginLink.Action.FILL, request);
                if (!answer.path("submitted").asBoolean(false)) {
                    return new Judged(step, form, progress);
                }
            } catch (BrowserLoginLink.Refused refusal) {
                log.warn("login fill skipped reason=service_{} site={}", refusal.code(), site);
                return new Judged(step, form, progress);
            } catch (RuntimeException ex) {
                // 제출했는지 모른다. 다시 보내지 않고 결과 모름으로 판단에 넘긴다
                log.warn("login fill answer lost site={} cause={}", site, FailureCause.trace(ex));
                return new Judged(LoginStep.UNKNOWN, null, progress, true);
            } finally {
                sent.values().forEach(chars -> Arrays.fill(chars, '\0'));
            }
            LoginStep submitted = step == LoginStep.WRONG ? LoginStep.CREDENTIALS : step;
            LoginForm.Progress after = progress(browserKey, host, Optional.of(submitted), form.timeOrigin(), new LinkedHashSet<>(fields));
            Judged judged = await(reader(browserKey, target, tab.tab()), tab.tab(), after, form.timeOrigin(), Double.NaN);
            if (judged.step() != LoginStep.LEFT && judged.form() != null && judged.form().timeOrigin() == form.timeOrigin()) {
                clear(browserKey, target, tab.tab(), site);
            }
            return new Judged(judged.step(), judged.form(), judged.progress(), true, Judged.passwordField(answer));
        }).orElseGet(() -> new Judged(LoginStep.UNKNOWN, null, before));
    }


    /** 최상위 판정의 그 종류 칸을 서비스가 다시 찾을 값이다. */
    private static Optional<LoginElementPick> basic(LoginServiceScreen screen, String kind) {
        return Optional.ofNullable(screen.basics().get(kind)).flatMap(screen::pick);
    }


    /** 마지막 칸과 같은 양식의 제출 단추다. 없으면 빈 값이고 서비스가 마지막 칸에서 Enter 를 보낸다. */
    private static Optional<LoginElementPick> basicSubmit(LoginServiceScreen screen, String lastKind) {
        Optional<LoginScreenDigest.Element> last = Optional.ofNullable(screen.basics().get(lastKind)).flatMap(screen.digest()::element);
        return last.filter(field -> field.form() >= 0).flatMap(field -> screen.digest().elements().stream()
            .filter(element -> element.frame() == 0 && element.button() && "submit".equals(element.type()) && !element.disabled()
                && element.form() == field.form())
            .findFirst()).flatMap(element -> screen.pick(element.n()));
    }


    /** 제출 뒤 같은 문서에 남은 비밀번호 칸을 비운다. 실패해도 던지지 않는다. */
    private void clear(BrowserKey browserKey, Target target, String tab, String site) {
        try {
            LoginServiceScreen now = reads.read(target, tab, reads.purpose(browserKey, tab, BrowserScreenLink.LOGIN), List.of(), BrowserScreenLink.LOGIN);
            service.call(target, BrowserLoginLink.Action.CLEAR, Map.of("tabId", tab, "purpose", "login", "site", site, "host", now.digest().host(),
                "documents", now.documents(), "frameId", now.documents().path(0).path("id").asString("")));
        } catch (RuntimeException ex) {
            log.debug("login form clear failed cause={}", FailureCause.trace(ex));
        }
    }


    /**
     * 전용 로그인 창과 그 창이 연 팝업의 번호와 주소다({@code login.tabs}). 브라우저가 꺼졌으면 빈 목록이다.
     *
     * @throws IllegalStateException 서비스가 거절했거나 닿지 못했다
     */
    List<BrowserWindow> loginPages(BrowserKey browserKey, String tab) {
        return loginTabs(browserKey, tab).stream().map(each -> new BrowserWindow(each.path("id").asString(""), "", each.path("url").asString(""))).toList();
    }


    /** 전용 로그인 창이 연 탭마다 그 탭을 연 탭이다. 브라우저가 꺼졌으면 빈 표다. 실패하면 던진다. */
    Map<String, String> loginOpeners(BrowserKey browserKey, String tab) {
        Map<String, String> openers = new HashMap<>();
        for (JsonNode each : loginTabs(browserKey, tab)) {
            if (each.path("parent").isString()) {
                openers.put(each.path("id").asString(""), each.path("parent").asString());
            }
        }
        return openers;
    }


    private List<JsonNode> loginTabs(BrowserKey browserKey, String tab) {
        return reads.with(browserKey, target -> {
            List<JsonNode> rows = new ArrayList<>();
            service.call(target, BrowserLoginLink.Action.TABS, Map.of("tabId", tab, "purpose", "login")).path("tabs").forEach(rows::add);
            return rows;
        }).orElse(List.of());
    }


    /** 그 탭에 닫지 않은 브라우저 확인 창이 떠 있는지 적는다. */
    void dialog(String tab, boolean open) {
        if (open) {
            dialogTabs.add(tab);
        } else {
            dialogTabs.remove(tab);
        }
    }


    /** 그 탭을 새로 고치고 문서를 다 읽을 때까지 기다린다. 읽지 못하면 거짓이다. */
    public boolean reload(BrowserKey browserKey, String tab) {
        return onService(browserKey, target -> {
            LoginTopRead now = reads.top(target, tab, WORK, BrowserScreenLink.LOGIN);
            resume(target, tab, now.tabUrl(), now.tabUrl());
            return true;
        }).orElse(false);
    }


    /**
     * 로그인이 끝난 뒤 멈춘 탭을 로그인을 시작할 때 기억한 작업 주소로 돌린다(docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」). 돌아간 화면을
     * 다시 판정해 끝을 뒤집지 않는다. 그 화면에 로그인이 다시 보이면 비서가 고리를 처음부터 다시 연다. 작업 주소가 거절되면 남은 화면이라도 새로 고친다.
     * 돌아가지 못하면 거짓이고, 비서의 다음 화면 읽기가 그 사실을 알리게 적어 둔다({@link BrowserWorkPages#notReturned}).
     */
    boolean resumeWork(BrowserKey browserKey, LoginTab tab) {
        if (tab.stuckTab() == null || tab.startUrl() == null) {
            return true;
        }
        AtomicReference<String> left = new AtomicReference<>(tab.startUrl());
        boolean returned = onService(browserKey, target -> {
            // 사람이 그 탭을 다른 화면으로 옮겼으면 입력을 지우지 않게 둔다
            if (!tab.startUrl().equals(reads.top(target, tab.stuckTab(), WORK, BrowserScreenLink.LOGIN).form().url())) {
                return true;
            }
            String url = tab.workUrl() != null ? tab.workUrl() : tab.startUrl();
            if (!https(url) || BrowserTabControl.nonPublicAddress(url)) {
                return false;
            }
            try {
                resume(target, tab.stuckTab(), tab.startUrl(), url);
                return true;
            } catch (BrowserLoginLink.Refused refused) {
                log.warn("login work page resume refused code={}", refused.code());
                left.set(refreshLeft(target, tab, url));
                // 이동한 뒤에 거절됐으면 이미 작업 주소에 있을 수 있다
                return tab.workUrl() != null && url.equals(left.get());
            }
        }).orElse(false);
        if (!returned) {
            workPages.notReturned(browserKey, tab.stuckTab(), left.get());
        }
        return returned;
    }


    /**
     * 작업 주소로 돌아가지 못한 탭에 로그인 전 화면이 남지 않게 지금 주소를 새로 고친다. 방금 거절된 주소가 지금 주소면 되풀이하지 않는다.
     * 새로 고침이 다른 주소로 옮길 수 있어, 도착한 화면의 주소를 돌려준다. 모르면 처음 주소다.
     */
    private String refreshLeft(Target target, LoginTab tab, String refusedUrl) {
        if (tab.startUrl().equals(refusedUrl)) {
            return tab.startUrl();
        }
        try {
            String arrived = resume(target, tab.stuckTab(), tab.startUrl(), tab.startUrl()).path("documents").path(0).path("url").asString("");
            return arrived.isEmpty() ? tab.startUrl() : arrived;
        } catch (BrowserLoginLink.Refused refused) {
            log.warn("login page refresh refused code={}", refused.code());
            return tab.startUrl();
        }
    }


    /** 판정만 한 번 한다. 진행이 있으면 그 진행으로 단계를 정한다. 읽지 못하면 {@link LoginStep#UNKNOWN} 이다. */
    public Judged judge(BrowserKey browserKey, LoginTab tab, LoginForm.Progress progress) {
        Optional<LoginForm> form = inspect(browserKey, tab.tab());
        return form.map(read -> new Judged(read.step(progress), read, progress)).orElseGet(() -> new Judged(LoginStep.UNKNOWN, null, progress));
    }


    /** 그 사용자의 판정에 쓸 진행이다. 로그인 호스트가 공개 웹 주소가 아닌지 함께 정한다. */
    public LoginForm.Progress progress(BrowserKey browserKey, String loginHost, Optional<LoginStep> submitted, double origin, Set<String> filled) {
        return new LoginForm.Progress(loginHost, submitted, origin, Set.copyOf(filled), BrowserTabControl.nonPublicAddress("https://" + loginHost + "/"));
    }


    /**
     * 로그인 탭의 넣은 칸을 비우고 닫은 뒤 탭이 없어진 것을 확인했는지 돌려준다(꺼진 브라우저는 참). 던지지 않는다. 잠금은 부르는 쪽이
     * {@link LoginTab#release()} 로 놓는다.
     */
    public boolean close(BrowserKey browserKey, String tab, Set<String> clear) {
        if (tabs.running(browserKey).isEmpty()) {
            return true;
        }
        return onService(browserKey, target -> closeOn(target, tab)).orElse(false);
    }


    /** 간편인증을 그만둔 작업 창과 그 창이 연 팝업을 닫는다. 닫힌 것을 확인하지 못했으면 거짓이다. */
    boolean closeWork(BrowserKey browserKey, String tab) {
        return tabs.running(browserKey).isEmpty() || onService(browserKey, target -> closeOn(target, tab, "auth")).orElse(false);
    }


    /**
     * Control Plane 이 다시 뜬 뒤 지킬 진행 기록 없이 남은 로그인 창을 닫는다(설계 「실패와 일관성」). 지금 로그인 잠금이 지키는 탭은 건너뛰고, 우리가 칸에 넣은
     * 표시가 남은 창({@code login.marked})과 나머지 탭마다 {@code login.close} 를 보낸다. 서비스가 전용 로그인 창과 그 창이 연 팝업만 닫고 보통 탭은 거절하므로,
     * 값을 넣기 전에 다시 떴을 때 남은 전용 창도 닫힌다. 간편인증은 비서의 작업 창에 본인 정보를 넣으므로 따로 받은 창({@code auth})을 작업 창으로 닫는다. 열린 결제 카드의 탭과 함께 닫힐 창은 남긴다. 던지지 않는다.
     *
     * @return 닫은 탭 수
     */
    public int closeLeftLoginTabs(BrowserKey browserKey, Set<String> paymentTabs) {
        if (loginHold.held(browserKey)) {
            return 0;
        }
        return onService(browserKey, target -> {
            // 창마다 닫을 용도다
            Map<String, String> candidates = new LinkedHashMap<>();
            JsonNode found = service.call(target, BrowserLoginLink.Action.MARKED, Map.of());
            found.path("marked").forEach(marked -> candidates.put(marked.asString(""), "login"));
            found.path("auth").forEach(marked -> candidates.put(marked.asString(""), "auth"));
            reads.tabIds(target).forEach(tab -> candidates.putIfAbsent(tab, "login"));
            int closed = 0;
            for (var candidate : candidates.entrySet()) {
                String tab = candidate.getKey();
                if (tab.isEmpty() || paymentTabs.contains(tab) || hasPaymentPopup(target, tab, paymentTabs)) {
                    continue;
                }
                if (loginHold.withScreen(browserKey,
                    () -> !loginHold.held(browserKey) && !loginHold.guarded(browserKey).contains(tab) && closeLeft(target, tab, candidate.getValue()))) {
                    closed++;
                }
            }
            return closed;
        }).orElse(0);
    }


    private boolean hasPaymentPopup(Target target, String tab, Set<String> paymentTabs) {
        if (paymentTabs.isEmpty()) {
            return false;
        }
        JsonNode relatives = service.call(target, BrowserLoginLink.Action.TABS, Map.of("tabId", tab, "purpose", "login")).path("tabs");
        return !relatives.isArray() || relatives.valueStream().anyMatch(relative -> paymentTabs.contains(relative.path("id").asString("")));
    }


    /** 남은 로그인 창이면 닫는다. 서비스가 전용 창이 아니라고 거절한 탭은 보통 탭이라 조용히 넘긴다. */
    private boolean closeLeft(Target target, String tab, String purpose) {
        try {
            return service.call(target, BrowserLoginLink.Action.CLOSE, Map.of("tabId", tab, "purpose", purpose)).path("closed").asBoolean(false);
        } catch (BrowserLoginLink.Refused refused) {
            if (!"page_changed".equals(refused.code())) {
                log.warn("left login tab close refused code={}", refused.code());
            }
            return false;
        } catch (RuntimeException ex) {
            log.warn("left login tab close failed cause={}", FailureCause.trace(ex));
            return false;
        }
    }


    /** 전용 로그인 창과 그 창이 연 팝업을 닫고 사라졌는지 돌려준다. 넣은 값은 창과 함께 버려진다. 던지지 않는다. */
    private boolean closeOn(Target target, String tab) {
        return closeOn(target, tab, "login");
    }


    private boolean closeOn(Target target, String tab, String purpose) {
        try {
            return service.call(target, BrowserLoginLink.Action.CLOSE, Map.of("tabId", tab, "purpose", purpose)).path("closed").asBoolean(false);
        } catch (RuntimeException ex) {
            log.warn("login tab close failed cause={}", FailureCause.trace(ex));
            return false;
        }
    }


    /** 연 뒤 기다려 읽은 화면이다. {@code https} 공개 주소가 아니면 화면이 비어 있다. {@code answered} 가 거짓이면 열기 요청이 실패해 이전 문서가 남은 것일 수 있다. */
    private record Loaded(Optional<LoginForm> form, boolean answered) {
    }


    /**
     * 전용 로그인 창에서 그 주소를 캐시와 서비스 워커 없이 연 뒤 판정이 1초 그대로일 때까지 기다린다. 열기 요청이 실패해도 창이 이미 옮겨 갔을 수 있어 기다림이
     * 화면을 본다.
     */
    private Loaded load(BrowserKey browserKey, Target target, String tab, String url) {
        String host = LoginReads.host(url);
        boolean answered = true;
        try {
            service.call(target, BrowserLoginLink.Action.REOPEN, Map.of("tabId", tab, "purpose", "login", "site",
                LoginReads.site(host), "host", host, "url", url));
        } catch (RuntimeException ex) {
            answered = false;
            log.info("login tab reopen answered no screen cause={}", FailureCause.trace(ex));
        }
        Judged judged = await(reader(browserKey, target, tab), tab, LoginForm.Progress.FRESH, Double.NaN, Double.NaN);
        return new Loaded(Optional.ofNullable(judged.form()).filter(form -> https(form.url())), answered);
    }


    /**
     * 작업 탭이 {@code url} 에 그대로 있을 때 {@code originalUrl} 로 돌린다({@code login.resume}). 같은 주소면 새로 고침이다. 탭이 옮겨 갔으면 서비스가 읽기만
     * 한다. {@code originalUrl} 은 서버가 기억한 주소({@link BrowserWorkPages})나 그 탭의 지금 주소만 준다. 서비스는 같은 등록 도메인의 공개 {@code https} 주소인지만
     * 보고, 탐색 기록에 있는지는 보지 않는다. 사이트가 {@code location.replace} 로 로그인 화면에 옮기면 작업 주소가 기록에 남지 않기 때문이다. 도착한 화면의 판정을 돌려주고, 실패하면 던진다.
     */
    private JsonNode resume(Target target, String tab, String url, String originalUrl) {
        String host = LoginReads.host(url);
        return service.call(target, BrowserLoginLink.Action.RESUME, Map.of("tabId", tab, "purpose", WORK, "site",
            LoginReads.site(host), "host", host, "url", url, "originalUrl", originalUrl));
    }


    /** 판정을 한 번 읽는 길이다. CDP 연결과 브라우저 서비스가 같은 기다림을 쓴다. */
    private interface FormReader {

        /** 지금 판정이다. 읽지 못하면 던진다. */
        LoginForm read();


        /** 탭이 아직 있는가. 거짓이면 더 기다리지 않는다. */
        boolean open();
    }


    /** 브라우저 서비스로 그 탭의 판정을 읽는 길이다. 읽지 못했을 때만 탭이 아직 있는지 묻는다. */
    private FormReader reader(BrowserKey browserKey, Target target, String tab) {
        String purpose = reads.purpose(browserKey, tab, BrowserScreenLink.LOGIN);
        return new FormReader() {
            @Override
            public LoginForm read() {
                return reads.top(target, tab, purpose, BrowserScreenLink.LOGIN).form();
            }


            @Override
            public boolean open() {
                try {
                    if (WORK.equals(purpose)) {
                        return reads.tabUrl(target, tab).isPresent();
                    }
                    return listed(target, tab, purpose);
                } catch (RuntimeException ex) {
                    // 있는지 모르면 닫힌 것으로 보지 않고 다음 차례에 다시 읽는다
                    return true;
                }
            }
        };
    }


    /**
     * 브라우저 서비스로 그 탭의 판정이 이어질 때까지 기다린다. 값을 넣고 제출한 뒤 쓴다.
     *
     * @param answered 제출한 문서에 칸이 그대로 남은 동안 사이트가 답했는지 묻는다. 참이 이어지면 상한까지 기다리지 않는다
     */
    Judged awaitOn(BrowserKey browserKey, Target target, String tab, LoginForm.Progress progress, double origin, BooleanSupplier answered) {
        return await(reader(browserKey, target, tab), tab, progress, origin, Double.NaN, answered);
    }


    private Judged await(FormReader reader, String tab, LoginForm.Progress progress, double origin, double staleOrigin) {
        return await(reader, tab, progress, origin, staleOrigin, () -> false);
    }


    private Judged await(FormReader reader, String tab, LoginForm.Progress progress, double origin, double staleOrigin, BooleanSupplier answered) {
        Timing time = timing;
        long deadline = System.nanoTime() + time.limit().toNanos();
        Judged last = null;
        // 마지막으로 읽은 화면이다. 상한을 넘으면 이 화면으로 같은 문서인지 보고 넣은 칸을 비운다
        LoginForm seen = null;
        long since = 0;
        while (System.nanoTime() < deadline) {
            sleep(time.poll());
            if (tab != null && dialogTabs.contains(tab)) {
                // 닫지 않은 확인 창이 떠 있으면 탭의 스크립트가 멈춰 화면을 읽지 못한다. 기다리지 않고 사람이 할 화면으로 돌려준다
                return new Judged(LoginStep.UNKNOWN, null, progress);
            }
            LoginForm form;
            try {
                form = reader.read();
            } catch (RuntimeException ex) {
                // 문서가 바뀌는 중이면 읽지 못한다. 다음 차례에 다시 읽는다. 탭이 닫혔으면(간편 로그인 팝업) 더 기다리지 않는다
                last = null;
                if (!reader.open()) {
                    break;
                }
                continue;
            }
            seen = form;
            LoginStep step = form.step(progress);
            // 제출한 문서에 칸이 그대로면 사이트가 아직 답하지 않은 것이다. 안내 창을 띄운 것처럼 답한 흔적이 있으면 그 화면이 이어지는지 본다
            boolean unchanged = form.timeOrigin() == origin && progress.submitted().filter(submitted -> submitted == step).isPresent();
            if ((unchanged && !answered.getAsBoolean()) || form.timeOrigin() == staleOrigin || form.url().isEmpty() || form.url().startsWith("about:")) {
                last = null;
                continue;
            }
            if (last == null || last.step() != step || last.form().timeOrigin() != form.timeOrigin() || !last.form().host().equals(form.host())) {
                last = new Judged(step, form, progress);
                since = System.nanoTime();
                continue;
            }
            // 제출 뒤 로그인 칸이 사라졌거나 칸을 둔 채 안내 창만 뜬 화면은 사이트가 다음 문서로 옮겨 가는 중일 수 있다. 판단에 넘기기 전에 더 오래 그대로인지 본다
            boolean moving = unchanged || progress.submitted().isPresent() && (step == LoginStep.UNKNOWN || step == LoginStep.LEFT);
            Duration needed = moving ? time.settled() : time.stable();
            if (System.nanoTime() - since >= needed.toNanos()) {
                // 칸이 그대로인 화면은 상한을 넘긴 때와 같게 단계를 정하지 않고 판단에 넘긴다
                return new Judged(unchanged ? LoginStep.UNKNOWN : step, form, progress);
            }
        }
        return new Judged(LoginStep.UNKNOWN, Double.isNaN(staleOrigin) ? seen : null, progress);
    }


    /**
     * 브라우저를 관리하는 proxy 에 닿는지 본다. {@link #onService} 는 닿지 못한 것도 빈 값으로 바꿔, 까닭을 나눠 알릴 자리가 이것을 부른다. 꺼진 브라우저는 던지지 않는다.
     *
     * @throws com.bifos.assistant.shared.error.ApiException 닿지 못했으면 {@code BROWSER_UNAVAILABLE}
     */
    void requireReachable(BrowserKey browserKey) {
        tabs.running(browserKey);
    }


    /** 로그인 탭의 지금 화면이 결제 화면인가. 읽지 못했으면 빈 값이고 부르는 쪽은 결제 화면일 수 있다고 본다. */
    Optional<Boolean> paymentScreen(BrowserKey browserKey, String tab) {
        return onService(browserKey, target -> reads.paymentScreen(target, tab).orElse(null));
    }


    /** 그 사용자 브라우저의 서비스에 일을 맡긴다. 브라우저가 꺼졌거나 일이 실패하면 빈 값이다. 화면 글과 주소는 로그에 넣지 않는다. */
    public <T> Optional<T> onService(BrowserKey browserKey, Function<Target, T> work) {
        try {
            return reads.with(browserKey, work);
        } catch (RuntimeException ex) {
            log.warn("login tab work failed cause={}", FailureCause.trace(ex));
            return Optional.empty();
        }
    }


    public static boolean https(String url) {
        try {
            BrowserTabControl.requireWebAddress(url);
        } catch (IllegalArgumentException ex) {
            return false;
        }
        return url.regionMatches(true, 0, "https://", 0, 8);
    }


    private static BrowserUsageHandle releasing(BrowserUsageHandle hold, BrowserUsageHandle guard) {
        return () -> {
            if (guard != null) {
                guard.close();
            }
            hold.close();
        };
    }


    static void sleep(Duration duration) {
        try {
            Thread.sleep(duration);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("login wait interrupted", ex);
        }
    }
}
