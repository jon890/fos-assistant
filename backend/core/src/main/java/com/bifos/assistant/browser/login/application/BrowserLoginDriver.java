package com.bifos.assistant.browser.login.application;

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
import com.bifos.assistant.browser.domain.CdpConnection;
import com.bifos.assistant.shared.error.FailureCause;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.CompletableFuture;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.ConsentWords;
import com.bifos.assistant.browser.domain.CdpEvent;
import com.bifos.assistant.browser.domain.CdpConnector;
import com.bifos.assistant.browser.domain.CdpTargets;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.LoginTopRead;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.KeepPress;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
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

    private static final String WORLD = "fos-login-form";
    /** 로그인 흐름이 읽거나 되돌리는 작업 탭의 용도다. 브라우저 서비스가 전용 로그인 창과 구분한다. */
    private static final String WORK = "work";

    private final BrowserTabControl tabs;
    private final CdpTargets targets;
    private final CdpConnector connector;
    private final BrowserLoginHold loginHold;
    private final BrowserUsage usage;
    private final BrowserAgentTabs agentTabs;
    private final BrowserWorkPages workPages;
    private final LoginReads reads;
    private final BrowserLoginLink service;
    /** 닫지 않은 브라우저 확인 창이 떠 있는 로그인 탭이다. 화면 안정 기다림이 그 탭을 더 읽지 않는다. 로그인 탭의 확인 창 받기가 적는다. */
    private final Set<String> dialogTabs = ConcurrentHashMap.newKeySet();
    /** {@link #onTab} 이 연 연결의 탭이다. 기다림이 그 탭에 확인 창이 떠 있는지 본다. */
    private final Map<CdpConnection, String> connectionTabs = new ConcurrentHashMap<>();
    /** 기다리는 시간이다. 테스트가 줄인다. */
    private volatile Timing timing = Timing.DEFAULT;
    /** 유지 누르기가 마우스 호출의 응답이나 창 열림을 기다리는 상한이다(login-keep 설계 「누르기 응답 기다림」). 테스트가 줄인다. */
    private volatile Duration keepWait = Duration.ofSeconds(2);


    /** 판정 간격, 바뀐 화면이 이어져야 하는 시간(제출 뒤 로그인 칸이 사라진 화면은 {@code settled}), 제출 뒤나 탭을 연 뒤 기다리는 상한이다. */
    private record Timing(Duration poll, Duration stable, Duration settled, Duration limit) {
        static final Timing DEFAULT = new Timing(Duration.ofMillis(500), Duration.ofSeconds(1), Duration.ofSeconds(3), Duration.ofSeconds(15));
    }


    /** 기다리는 시간을 바꾼다. 테스트가 쓴다. */
    void timing(Duration poll, Duration stable, Duration settled, Duration limit) {
        this.timing = new Timing(poll, stable, settled, limit);
    }


    /** 유지 누르기의 기다림 상한을 바꾼다. 테스트가 쓴다. */
    void keepWait(Duration wait) {
        this.keepWait = wait;
    }


    /** 판단의 유지 요소와 그 문서다. */
    private record KeepTarget(LoginScreenDigest.Doc doc, LoginScreenDigest.Element element) {
    }


    /**
     * 판단이 고른 유지 선택이나 유지 질문 단추를 경계를 모두 지날 때만 누른다(login-keep 설계 「켜고 누르는 경계」, 「유지 누르기의 확인 창」 의 서버 길).
     * {@code connection} 은 값을 넣는 탭({@link LoginEntry#working()})의 연결이어야 한다. 흐름 조건(그 단계에서 누를 때인지)은 부르는 쪽이 본다.
     * 한 문서의 한 요소는 한 번만 누른다. 다시 오면 켜짐만 읽는다. 누른 뒤 뜬 {@code alert} 은 닫고 {@code confirm}, {@code prompt} 는 취소한다. 창의
     * 글은 읽지도 적지도 않는다. 유지 질문 단추는 다시 읽을 켜짐이 없으므로, 누른 뒤 창을 취소했으면 사이트가 유지를 받지 않은 것으로 보고 켜지 않은 것으로 센다.
     * 읽기나 누르기가 실패하면 던진다. 부르는 쪽이 켜지 않은 것으로 본다.
     *
     * @param dialog 유지 질문({@code keep_ask}) 단추면 참이다. 동의 낱말 확인에 그 대화 상자의 글 전체를 함께 본다
     */
    KeepPress keep(CdpConnection connection, LoginEntry entry, JudgeSlot.Result judged, LoginScreenDigest digest, boolean dialog) {
        Optional<KeepTarget> target = keepTarget(entry, judged, digest, dialog);
        if (target.isEmpty()) {
            return KeepPress.NONE;
        }
        LoginScreenDigest.Doc doc = target.get().doc();
        LoginScreenDigest.Element element = target.get().element();
        LoginScreenScript.Kept kept = LoginScreenScript.keep(connection, doc, element, dialog);
        if (!kept.ok() || ConsentWords.mentions(kept.consent())) {
            return KeepPress.NONE;
        }
        if (!dialog && kept.checked()) {
            return KeepPress.ALREADY;
        }
        if (!entry.keepTried.add(doc.timeOrigin() + ":" + element.n())) {
            return KeepPress.TRIED;
        }
        Pressed pressed = press(connection, entry, kept.x(), kept.y());
        if (pressed == Pressed.MISSED) {
            return KeepPress.NONE;
        }
        if (dialog) {
            return pressed == Pressed.CLICKED ? KeepPress.PRESSED : KeepPress.NONE;
        }
        LoginScreenScript.Kept after = LoginScreenScript.keep(connection, doc, element, false);
        return after.ok() && after.checked() ? KeepPress.PRESSED : KeepPress.NONE;
    }


    /**
     * 원격 화면을 넘기기 전에 카드가 보인 판단의 유지 선택을 로그인 탭에서 켜고, 켠 요소에 표시({@code data-fos-keep})를 남긴다(login-keep 설계 「원격 화면」).
     * 켜기는 서버 길과 같다. 누른 뒤 뜬 {@code alert} 은 닫고 {@code confirm}, {@code prompt} 는 취소한 뒤 켜짐을 다시 읽는다. 창이 뜬 뒤 붙은 연결은 그 창을
     * 받지 못해 원격 화면의 사람에게 보이지 않기 때문이다(설계 DECISION14). 표시를 남기지 못하면 제출 감지가 켜짐을 받지 못하므로 켜지 않은 것으로 본다.
     * 읽기나 누르기가 실패하면 던진다.
     */
    KeepPress keepBeforeScreen(LoginEntry entry, JudgeSlot.Result shown) {
        return onTab(entry.userId, entry.working().tab(), connection -> {
            LoginScreenDigest digest = LoginScreenScript.read(connection, LoginScreenScript.DIGEST, BrowserTabControl::nonPublicAddress);
            KeepPress keep = keep(connection, entry, shown, digest, false);
            if (keep != KeepPress.PRESSED) {
                return keep;
            }
            return keepTarget(entry, shown, digest, false).filter(target -> LoginScreenScript.markKeep(connection, target.doc(), target.element()))
                .map(target -> KeepPress.PRESSED).orElse(KeepPress.NONE);
        }).orElse(KeepPress.NONE);
    }


    /** 판단이 고른 유지 선택이 지금 켜져 있는가. 제출 직전에 다시 읽는다. 찾지 못하면 거짓이고, 읽기가 실패하면 던진다. */
    boolean keptNow(CdpConnection connection, LoginEntry entry, JudgeSlot.Result judged, LoginScreenDigest digest) {
        return keepTarget(entry, judged, digest, false).map(target -> LoginScreenScript.keep(connection, target.doc(), target.element(), false))
            .filter(kept -> kept.ok() && kept.checked() && !ConsentWords.mentions(kept.consent())).isPresent();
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


    /**
     * 그 좌표를 누른다. 같은 탭에 창 받기 연결을 따로 붙이고 진행 기록에 누르는 중 표시를 둔 뒤 누르고, 마우스 호출의 응답이나 창 열림 사건 중 먼저 오는 쪽까지
     * {@link #keepWait} 안에서 기다린다. 창이 뜨면 {@code alert} 은 확인, 나머지는 취소로 닫는다. 창도 응답도 없이 시간이 다 되면 누르지 못한 것으로 본다.
     * 공유 연결이라 시간이 다 되어도 {@code connection} 은 닫지 않는다. 창을 닫았으면 그 닫힘 사건까지 기다린 뒤 누르는 중 표시를 내린다. 카드 흐름의 창
     * 받기가 늦게 받은 그 창을 사이트 거부 글로 적지 않게 하려는 것이다.
     */
    private Pressed press(CdpConnection connection, LoginEntry entry, double x, double y) {
        Optional<RunningBrowser> running = tabs.running(entry.userId);
        if (running.isEmpty()) {
            return Pressed.MISSED;
        }
        CompletableFuture<Boolean> opened = new CompletableFuture<>();
        CompletableFuture<Boolean> closed = new CompletableFuture<>();
        AtomicReference<CdpConnection> held = new AtomicReference<>();
        long wait = keepWait.toMillis();
        entry.keeping = true;
        try (CdpConnection dialogs = connector.connect(running.get().cdp(), entry.working().tab(), event -> keepDialog(event, held.get(), opened, closed),
            () -> {
            })) {
            held.set(dialogs);
            dialogs.send("Page.enable", Map.of()).join();
            CompletableFuture<JsonNode> mouse = connection.send("Input.dispatchMouseEvent", Map.of("type", "mousePressed", "x", x, "y", y, "button", "left",
                "clickCount", 1)).thenCompose(
                    ignored -> connection.send("Input.dispatchMouseEvent", Map.of("type", "mouseReleased", "x", x, "y", y, "button",
                        "left", "clickCount", 1)));
            try {
                CompletableFuture.anyOf(mouse, opened).get(wait, TimeUnit.MILLISECONDS);
            } catch (TimeoutException ex) {
                log.info("login keep press timed out");
                return Pressed.MISSED;
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("login keep interrupted", ex);
            } catch (ExecutionException ex) {
                throw new CompletionException(ex.getCause());
            }
            if (opened.isDone()) {
                // 창을 닫으면 마우스 응답이 풀린다. 닫힘 사건과 그 응답을 제한 안에서 기다린다
                closed.completeOnTimeout(false, wait, TimeUnit.MILLISECONDS).join();
                mouse.handle((ignored, failure) -> null).completeOnTimeout(null, wait, TimeUnit.MILLISECONDS).join();
                return opened.join() ? Pressed.CLICKED : Pressed.CANCELED;
            }
            return Pressed.CLICKED;
        } finally {
            entry.keeping = false;
        }
    }


    /** 한 번 누른 결과다. 누르지 못했거나, 눌렀거나, 누른 뒤 뜬 창을 취소했다. */
    private enum Pressed {
        MISSED,
        CLICKED,
        CANCELED
    }


    /**
     * 유지 누르기 동안 그 탭의 확인 창 사건을 받는다. 사건 스레드에서 돌므로 CDP 응답을 기다리지 않는다. 창 글은 읽지 않는다. {@code opened} 는 확인으로 닫은
     * {@code alert} 이면 참, 취소로 닫은 창이면 거짓으로 끝난다.
     */
    static void keepDialog(CdpEvent event, CdpConnection connection, CompletableFuture<Boolean> opened, CompletableFuture<Boolean> closed) {
        if ("Page.javascriptDialogClosed".equals(event.method())) {
            closed.complete(true);
            return;
        }
        if (!"Page.javascriptDialogOpening".equals(event.method())) {
            return;
        }
        boolean alert = "alert".equals(event.params().path("type").asString(""));
        if (connection != null) {
            connection.send("Page.handleJavaScriptDialog", Map.of("accept", alert));
        }
        log.info("login keep dialog closed kind={}", alert ? "alert" : "other");
        opened.complete(alert);
    }


    /** 그 탭을 판정 식으로 읽기만 한다. 읽지 못하면 빈 값이다. */
    public Optional<LoginForm> inspect(Long userId, String tab) {
        return onService(userId, target -> reads.top(target, tab, reads.purpose(userId, tab, BrowserScreenLink.LOGIN), BrowserScreenLink.LOGIN).form());
    }


    /** 판정이 1초 이어진 화면을 읽는다. 시간이 다 되면 마지막에 읽은 화면, 브라우저나 탭이 없으면 빈 값이다. */
    public Optional<LoginForm> settle(Long userId, String tab) {
        return onService(userId, target -> await(reader(userId, target, tab), tab, LoginForm.Progress.FRESH, Double.NaN, Double.NaN).form());
    }


    /**
     * 로그인 잠금 아래 멈춘 탭의 HTTPS 공개 주소를 새 전용 로그인 창으로 연다(browser-service 설계 「6단계 로그인 값 넣기」 의 {@code login.open}). 공개 웹 주소가
     * 아니면 빈 값이다. 창을 연 응답을 잃으면 같은 열기 표지로 그 창을 찾아 닫는다.
     */
    public Optional<LoginTab> open(Long userId, String stuckTab) {
        RunningBrowser browser = tabs.running(userId).orElse(null);
        if (browser == null) {
            return Optional.empty();
        }
        return onService(userId, target -> {
            LoginTopRead stuck = reads.top(target, stuckTab, WORK, BrowserScreenLink.LOGIN);
            String url = stuck.tabUrl();
            String site = LoginReads.site(LoginReads.host(url));
            if (!https(url) || BrowserTabControl.nonPublicAddress(url)) {
                return null;
            }
            String sourceHost = WebHosts.host(url);
            AtomicReference<String> loginHost = new AtomicReference<>();
            BrowserUsageHandle hold = loginHold.hold(userId, browser.browser().id(),
                each -> loginHost.get() == null || LoginSites.cookieDomain(each, loginHost.get()) || LoginSites.cookieDomain(each, sourceHost));
            String created = null;
            BrowserUsageHandle guard = null;
            try {
                created = create(target, Map.of("tabId", stuckTab, "purpose", WORK, "site", site, "host", LoginReads.host(url), "url", url));
                guard = loginHold.guard(userId, created);
                LoginForm form = load(userId, target, created, url);
                loginHost.set(form.host());
                // 로그인을 시작하는 지금 작업 주소를 정해 둔다. 멈춘 탭의 로그인 주소와 같으면 작업 주소가 아니다
                String work = workPages.last(userId, stuckTab).filter(page -> !page.equals(url)).orElse(null);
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
     */
    public Judged fill(Long userId, LoginTab tab, LoginForm.Progress before, LoginValues values) {
        try (BrowserUsageHandle ignored = agentHold(userId, tab.tab())) {
            return fillHeld(userId, tab, before, values);
        }
    }


    /** 그 탭을 에이전트가 쥔 탭으로 두어 원격 화면의 사람 입력을 버린다. 브라우저가 꺼졌으면 아무것도 하지 않는다. */
    BrowserUsageHandle agentHold(Long userId, String tab) {
        return tabs.running(userId).map(browser -> agentTabs.hold(browser.browser().id(), tab)).orElse(() -> {
        });
    }


    /** 카드 단추를 누른 뒤 판정이 바뀌어 그대로 이어질 때까지(상한 안에서) 기다린다. 읽지 못하면 {@link LoginStep#UNKNOWN} 이다. */
    Judged settle(Long userId, LoginTab tab, LoginForm.Progress progress) {
        return onService(userId, target -> await(reader(userId, target, tab.tab()), tab.tab(), progress, Double.NaN, Double.NaN))
            .orElseGet(() -> new Judged(LoginStep.UNKNOWN, null, progress));
    }


    /** 로그인 탭을 처음 주소로 캐시와 서비스 워커 없이 다시 연다. 처음 주소를 모르거나 열지 못하면 거짓이다. */
    boolean reopen(Long userId, LoginTab tab) {
        if (tab.startUrl() == null) {
            return false;
        }
        return onService(userId, target -> load(userId, target, tab.tab(), tab.startUrl()) != null).orElse(false);
    }


    private Judged fillHeld(Long userId, LoginTab tab, LoginForm.Progress before, LoginValues values) {
        return onTab(userId, tab.tab(), connection -> {
            long context = isolatedContext(connection);
            LoginForm form = LoginFormScript.parse(evaluate(connection, context, LoginFormScript.EXPRESSION));
            // 값은 로그인 탭 사이트(등록 도메인) 아래 화면에 넣고, 넣은 화면의 호스트를 제출 뒤 판정의 기준으로 삼는다(설계 「PR9 값을 넣는 범위」)
            boolean inSite = LoginSites.belongs(form.host(), LoginSites.site(tab.loginHost()).orElse(tab.loginHost()));
            String host = inSite ? form.host() : tab.loginHost();
            LoginForm.Progress progress = progress(userId, host, before.submitted(), before.submittedOrigin(), before.filled());
            LoginStep step = form.step(progress);
            List<String> fields = form.cardFields(step);
            Optional<String> refused = fields.isEmpty() ? Optional.of("no_fields_" + step.name().toLowerCase(Locale.ROOT))
                : !Set.copyOf(fields).equals(values.fields()) ? Optional.of("fields_mismatch")
                    : !form.https() ? Optional.of("not_https")
                        : !inSite ? Optional.of("other_site")
                            : BrowserTabControl.nonPublicAddress(form.url()) ? Optional.of("non_public")
                                : form.count("password") > 1 ? Optional.of("field_refused_password_count" + form.count("password")) : Optional.empty();
            if (refused.isPresent()) {
                // 값, 주소, 화면 글 없이 까닭의 종류만 남긴다. 판단으로 넣는 길(LoginFill)과 같은 형식이다
                log.warn("login fill skipped reason={} site={}", refused.get(), LoginSites.site(tab.loginHost()).orElse(tab.loginHost()));
                return new Judged(step, form, progress);
            }
            try {
                for (String field : fields) {
                    int n = form.first(field).orElseThrow().n();
                    if (!ok(evaluate(connection, context, LoginFormScript.focus(n, field)))) {
                        clear(connection, Set.copyOf(fields));
                        return new Judged(LoginStep.UNKNOWN, form, progress);
                    }
                    byte[] value = values.get(field).orElseThrow();
                    connection.send("Input.insertText", Map.of("text", new String(value, StandardCharsets.UTF_8))).join();
                }
                submit(connection, context, form.first(fields.get(fields.size() - 1)).orElseThrow().n());
            } catch (RuntimeException ex) {
                // 넣는 도중 실패하면 이미 넣은 칸을 비운다
                clear(connection, Set.copyOf(fields));
                throw ex;
            }
            LoginStep submitted = step == LoginStep.WRONG ? LoginStep.CREDENTIALS : step;
            LoginForm.Progress after = progress(userId, host, Optional.of(submitted), form.timeOrigin(), new LinkedHashSet<>(fields));
            Judged judged = await(connection, after, form.timeOrigin());
            if (judged.step() != LoginStep.LEFT && judged.form() != null && judged.form().timeOrigin() == form.timeOrigin()) {
                clear(connection, after.filled());
            }
            return new Judged(judged.step(), judged.form(), judged.progress(), true);
        }).orElseGet(() -> new Judged(LoginStep.UNKNOWN, null, before));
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
    public boolean reload(Long userId, String tab) {
        return onService(userId, target -> {
            LoginTopRead now = reads.top(target, tab, WORK, BrowserScreenLink.LOGIN);
            resume(target, tab, now.tabUrl(), now.tabUrl());
            return true;
        }).orElse(false);
    }


    /**
     * 로그인이 끝난 뒤 멈춘 탭을 로그인을 시작할 때 기억한 작업 주소로 돌린다(docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」). 돌아간 화면을
     * 다시 판정해 끝을 뒤집지 않는다. 그 화면에 로그인이 다시 보이면 비서가 고리를 처음부터 다시 연다. 열지 못하면 거짓이다.
     */
    boolean resumeWork(Long userId, LoginTab tab) {
        if (tab.stuckTab() == null || tab.startUrl() == null) {
            return true;
        }
        return onService(userId, target -> {
            // 사람이 그 탭을 다른 화면으로 옮겼으면 입력을 지우지 않게 둔다
            if (!tab.startUrl().equals(reads.top(target, tab.stuckTab(), WORK, BrowserScreenLink.LOGIN).form().url())) {
                return true;
            }
            String url = tab.workUrl() != null ? tab.workUrl() : tab.startUrl();
            if (!https(url) || BrowserTabControl.nonPublicAddress(url)) {
                return false;
            }
            resume(target, tab.stuckTab(), tab.startUrl(), url);
            return true;
        }).orElse(false);
    }


    /** 판정만 한 번 한다. 진행이 있으면 그 진행으로 단계를 정한다. 읽지 못하면 {@link LoginStep#UNKNOWN} 이다. */
    public Judged judge(Long userId, LoginTab tab, LoginForm.Progress progress) {
        Optional<LoginForm> form = inspect(userId, tab.tab());
        return form.map(read -> new Judged(read.step(progress), read, progress)).orElseGet(() -> new Judged(LoginStep.UNKNOWN, null, progress));
    }


    /** 그 사용자의 판정에 쓸 진행이다. 로그인 호스트가 공개 웹 주소가 아닌지 함께 정한다. */
    public LoginForm.Progress progress(Long userId, String loginHost, Optional<LoginStep> submitted, double origin, Set<String> filled) {
        return new LoginForm.Progress(loginHost, submitted, origin, Set.copyOf(filled), BrowserTabControl.nonPublicAddress("https://" + loginHost + "/"));
    }


    /**
     * 로그인 탭의 넣은 칸을 비우고 닫은 뒤 탭이 없어진 것을 확인했는지 돌려준다(꺼진 브라우저는 참). 던지지 않는다. 잠금은 부르는 쪽이
     * {@link LoginTab#release()} 로 놓는다.
     */
    public boolean close(Long userId, String tab, Set<String> clear) {
        if (tabs.running(userId).isEmpty()) {
            return true;
        }
        return onService(userId, target -> closeOn(target, tab)).orElse(false);
    }


    /**
     * Control Plane 이 다시 뜬 뒤 지킬 진행 기록 없이 남은 로그인 창을 닫는다(설계 「실패와 일관성」). 지금 로그인 잠금이 지키는 탭은 건너뛰고, 우리가 칸에 넣은
     * 표시가 남은 창({@code login.marked})과 나머지 탭마다 {@code login.close} 를 보낸다. 서비스가 전용 로그인 창과 그 창이 연 팝업만 닫고 보통 탭은 거절하므로,
     * 값을 넣기 전에 다시 떴을 때 남은 전용 창도 닫힌다. 열린 결제 카드의 탭과 함께 닫힐 창은 남긴다. 던지지 않는다.
     *
     * @return 닫은 탭 수
     */
    public int closeLeftLoginTabs(Long userId, Set<String> paymentTabs) {
        if (loginHold.held(userId)) {
            return 0;
        }
        return onService(userId, target -> {
            Set<String> candidates = new LinkedHashSet<>();
            service.call(target, BrowserLoginLink.Action.MARKED, Map.of()).path("marked").forEach(marked -> candidates.add(marked.asString("")));
            candidates.addAll(reads.tabIds(target));
            int closed = 0;
            for (String tab : candidates) {
                if (tab.isEmpty() || paymentTabs.contains(tab) || hasPaymentPopup(target, tab, paymentTabs)) {
                    continue;
                }
                if (loginHold.withScreen(userId,
                    () -> !loginHold.held(userId) && !loginHold.guarded(userId).contains(tab) && closeLeft(target, tab))) {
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
    private boolean closeLeft(Target target, String tab) {
        try {
            return service.call(target, BrowserLoginLink.Action.CLOSE, Map.of("tabId", tab, "purpose", "login")).path("closed").asBoolean(false);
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
        try {
            return service.call(target, BrowserLoginLink.Action.CLOSE, Map.of("tabId", tab, "purpose", "login")).path("closed").asBoolean(false);
        } catch (RuntimeException ex) {
            log.warn("login tab close failed cause={}", FailureCause.trace(ex));
            return false;
        }
    }


    /**
     * 전용 로그인 창에서 그 주소를 캐시와 서비스 워커 없이 연 뒤 판정이 1초 그대로일 때까지 기다린다. 열기 요청이 실패해도 창이 이미 옮겨 갔을 수 있어 기다림이
     * 화면을 본다. 기다린 화면이 {@code https} 공개 주소가 아니면 던진다.
     */
    private LoginForm load(Long userId, Target target, String tab, String url) {
        String host = LoginReads.host(url);
        try {
            service.call(target, BrowserLoginLink.Action.REOPEN, Map.of("tabId", tab, "purpose", "login", "site",
                LoginReads.site(host), "host", host, "url", url));
        } catch (RuntimeException ex) {
            log.info("login tab reopen answered no screen cause={}", FailureCause.trace(ex));
        }
        Judged judged = await(reader(userId, target, tab), tab, LoginForm.Progress.FRESH, Double.NaN, Double.NaN);
        if (judged.form() == null || !https(judged.form().url())) {
            throw new IllegalStateException("login tab did not load");
        }
        return judged.form();
    }


    /**
     * 작업 탭이 {@code url} 에 그대로 있을 때 현재 탐색 기록의 {@code originalUrl} 로 돌린다({@code login.resume}). 같은 주소면 새로 고침이다. 탭이 옮겨 갔으면
     * 서비스가 읽기만 한다. 실패하면 던진다.
     */
    private void resume(Target target, String tab, String url, String originalUrl) {
        String host = LoginReads.host(url);
        service.call(target, BrowserLoginLink.Action.RESUME, Map.of("tabId", tab, "purpose", WORK, "site",
            LoginReads.site(host), "host", host, "url", url, "originalUrl", originalUrl));
    }


    /** 새 판정이 이어질 때까지 기다린다. 제출 문서의 단계가 그대로면 더 기다리고, 시간이 다 되면 {@link LoginStep#UNKNOWN} 이다. */
    Judged await(CdpConnection connection, LoginForm.Progress progress, double origin) {
        return await(connection, progress, origin, Double.NaN);
    }


    Judged await(CdpConnection connection, LoginForm.Progress progress, double origin, double staleOrigin) {
        FormReader reader = new FormReader() {
            @Override
            public LoginForm read() {
                return BrowserLoginDriver.read(connection);
            }


            @Override
            public boolean open() {
                return connection.open();
            }
        };
        return await(reader, connectionTabs.get(connection), progress, origin, staleOrigin);
    }


    /** 판정을 한 번 읽는 길이다. CDP 연결과 브라우저 서비스가 같은 기다림을 쓴다. */
    private interface FormReader {

        /** 지금 판정이다. 읽지 못하면 던진다. */
        LoginForm read();


        /** 탭이 아직 있는가. 거짓이면 더 기다리지 않는다. */
        boolean open();
    }


    /** 브라우저 서비스로 그 탭의 판정을 읽는 길이다. 읽지 못했을 때만 탭이 아직 있는지 묻는다. */
    private FormReader reader(Long userId, Target target, String tab) {
        String purpose = reads.purpose(userId, tab, BrowserScreenLink.LOGIN);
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
                    for (JsonNode each : service.call(target, BrowserLoginLink.Action.TABS, Map.of("tabId", tab, "purpose", purpose)).path("tabs")) {
                        if (tab.equals(each.path("id").asString(""))) {
                            return true;
                        }
                    }
                    return false;
                } catch (RuntimeException ex) {
                    // 있는지 모르면 닫힌 것으로 보지 않고 다음 차례에 다시 읽는다
                    return true;
                }
            }
        };
    }


    private Judged await(FormReader reader, String tab, LoginForm.Progress progress, double origin, double staleOrigin) {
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
            boolean waiting = form.timeOrigin() == origin && progress.submitted().filter(submitted -> submitted == step).isPresent();
            if (waiting || form.timeOrigin() == staleOrigin || form.url().isEmpty() || form.url().startsWith("about:")) {
                last = null;
                continue;
            }
            if (last == null || last.step() != step || last.form().timeOrigin() != form.timeOrigin() || !last.form().host().equals(form.host())) {
                last = new Judged(step, form, progress);
                since = System.nanoTime();
                continue;
            }
            // 제출 뒤 로그인 칸이 사라진 화면은 사이트가 다음 문서로 옮겨 가는 중일 수 있다. 판단에 넘기기 전에 더 오래 그대로인지 본다
            boolean moving = progress.submitted().isPresent() && (step == LoginStep.UNKNOWN || step == LoginStep.LEFT);
            Duration needed = moving ? time.settled() : time.stable();
            if (System.nanoTime() - since >= needed.toNanos()) {
                return new Judged(step, form, progress);
            }
        }
        return new Judged(LoginStep.UNKNOWN, Double.isNaN(staleOrigin) ? seen : null, progress);
    }


    /** 그 칸 양식의 제출 단추 가운데를 누르고, 단추가 없으면 Enter 를 보낸다. */
    private static void submit(CdpConnection connection, long context, int n) {
        JsonNode answer = LoginFormScript.value(evaluate(connection, context, LoginFormScript.submit(n)));
        if (!answer.path("ok").asBoolean(false)) {
            throw new IllegalStateException("login submit target missing");
        }
        if (answer.path("enter").asBoolean(false)) {
            for (String type : List.of("keyDown", "keyUp")) {
                connection.send("Input.dispatchKeyEvent", Map.of("type", type, "key", "Enter", "code", "Enter", "windowsVirtualKeyCode", 13,
                    "nativeVirtualKeyCode", 13, "text", "\r")).join();
            }
            return;
        }
        double x = answer.path("x").asDouble();
        double y = answer.path("y").asDouble();
        for (String type : List.of("mousePressed", "mouseReleased")) {
            connection.send("Input.dispatchMouseEvent", Map.of("type", type, "x", x, "y", y, "button", "left", "clickCount", 1)).join();
        }
    }


    private static void clear(CdpConnection connection, Set<String> kinds) {
        try {
            evaluate(connection, isolatedContext(connection), LoginFormScript.clear(kinds));
        } catch (IllegalStateException | CompletionException ex) {
            log.debug("login form clear failed cause={}", FailureCause.trace(ex));
        }
    }


    static LoginForm read(CdpConnection connection) {
        return LoginFormScript.parse(evaluate(connection, isolatedContext(connection), LoginFormScript.EXPRESSION));
    }


    /** 그 탭에 붙어 일을 한다. 브라우저가 꺼졌거나 탭이 없으면 빈 값이다. */
    <T> Optional<T> onTab(Long userId, String tab, Function<CdpConnection, T> work) {
        Optional<RunningBrowser> running = tabs.running(userId);
        if (running.isEmpty()) {
            return Optional.empty();
        }
        // 탭 목록 읽기와 사용 표시도 같은 catch 안에 둔다. 머신이 바빠 목록 읽기가 시간을 넘기면 뒤 따라가기가 죽지 않고 다음 차례에 다시 본다
        try (BrowserUsageHandle ignored = usage.open(running.get().browser().id())) {
            if (targets.list(running.get().cdp()).stream().noneMatch(page -> page.id().equals(tab))) {
                return Optional.empty();
            }
            try (CdpConnection connection = connector.connect(running.get().cdp(), tab, event -> {
            }, () -> {
            })) {
                connectionTabs.put(connection, tab);
                try {
                    return Optional.ofNullable(work.apply(connection));
                } finally {
                    connectionTabs.remove(connection);
                }
            }
        } catch (CompletionException | IllegalStateException ex) {
            log.warn("login tab work failed cause={}", FailureCause.trace(ex));
            return Optional.empty();
        }
    }


    /** 그 사용자 브라우저의 서비스에 일을 맡긴다. 브라우저가 꺼졌거나 일이 실패하면 빈 값이다. 화면 글과 주소는 로그에 넣지 않는다. */
    private <T> Optional<T> onService(Long userId, Function<Target, T> work) {
        try {
            return reads.with(userId, work);
        } catch (RuntimeException ex) {
            log.warn("login tab work failed cause={}", FailureCause.trace(ex));
            return Optional.empty();
        }
    }


    static long isolatedContext(CdpConnection connection) {
        String frame = connection.send("Page.getFrameTree", Map.of()).join().path("frameTree").path("frame").path("id").asString("");
        long context = connection.send("Page.createIsolatedWorld", Map.of("frameId", frame, "worldName", WORLD)).join().path("executionContextId").asLong(0);
        if (frame.isEmpty() || context == 0) {
            throw new IllegalStateException("login form context missing");
        }
        return context;
    }


    static JsonNode evaluate(CdpConnection connection, long context, String expression) {
        return connection.send("Runtime.evaluate", Map.of("expression", expression, "returnByValue", true, "contextId", context)).join();
    }


    private static boolean ok(JsonNode result) {
        return LoginFormScript.value(result).path("ok").asBoolean(false);
    }


    static boolean https(String url) {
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
