package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserAgentTabs;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.BrowserUsage;
import com.bifos.assistant.browser.application.dto.RunningBrowser;
import com.bifos.assistant.browser.application.port.BrowserUsageHandle;
import com.bifos.assistant.browser.domain.CdpConnection;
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
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.browser.domain.CdpTargets;
import com.bifos.assistant.browser.domain.WebHosts;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.KeepPress;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.Predicate;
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

    private final BrowserTabControl tabs;
    private final CdpTargets targets;
    private final CdpConnector connector;
    private final BrowserLoginHold loginHold;
    private final BrowserUsage usage;
    private final BrowserAgentTabs agentTabs;
    /** 닫지 않은 브라우저 확인 창이 떠 있는 로그인 탭이다. 화면 안정 기다림이 그 탭을 더 읽지 않는다. 로그인 탭의 확인 창 받기가 적는다. */
    private final Set<String> dialogTabs = ConcurrentHashMap.newKeySet();
    /** {@link #onTab} 이 연 연결의 탭이다. 기다림이 그 탭에 확인 창이 떠 있는지 본다. */
    private final Map<CdpConnection, String> connectionTabs = new ConcurrentHashMap<>();
    /** 기다리는 시간이다. 테스트가 줄인다. */
    private volatile Timing timing = Timing.DEFAULT;
    /** 유지 누르기가 마우스 호출의 응답이나 창 열림을 기다리는 상한이다(login-keep 설계 「누르기 응답 기다림」). 테스트가 줄인다. */
    private volatile Duration keepWait = Duration.ofSeconds(2);


    /** 판정 간격, 바뀐 화면이 이어져야 하는 시간({@code SETTLED} 은 따로), 제출 뒤나 탭을 연 뒤 기다리는 상한이다. */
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
        return onTab(userId, tab, BrowserLoginDriver::read);
    }


    /** 판정이 1초 이어진 화면을 읽는다. 시간이 다 되면 마지막에 읽은 화면, 브라우저나 탭이 없으면 빈 값이다. */
    public Optional<LoginForm> settle(Long userId, String tab) {
        return onTab(userId, tab, connection -> await(connection, LoginForm.Progress.FRESH, Double.NaN).form());
    }


    /** 로그인 잠금 아래 멈춘 탭의 HTTPS 공개 주소를 새 탭으로 연다. 공개 웹 주소가 아니면 빈 값이다. */
    public Optional<LoginTab> open(Long userId, String stuckTab) {
        RunningBrowser browser = tabs.running(userId).orElse(null);
        if (browser == null) {
            return Optional.empty();
        }
        try (BrowserUsageHandle ignored = usage.open(browser.browser().id())) {
            Optional<String> url = targets.list(browser.cdp()).stream().filter(page -> page.id().equals(stuckTab)).map(CdpTarget::url).findFirst()
                .filter(each -> https(each) && !BrowserTabControl.nonPublicAddress(each));
            if (url.isEmpty()) {
                return Optional.empty();
            }
            String sourceHost = WebHosts.host(url.get());
            AtomicReference<String> loginHost = new AtomicReference<>();
            BrowserUsageHandle hold = loginHold.hold(userId, browser.browser().id(),
                site -> loginHost.get() == null || LoginSites.cookieDomain(site, loginHost.get()) || LoginSites.cookieDomain(site, sourceHost));
            String created = null;
            BrowserUsageHandle guard = null;
            try {
                created = targets.create(browser.cdp(), "about:blank").id();
                guard = loginHold.guard(userId, created);
                LoginForm form = load(browser, created, url.get());
                loginHost.set(form.host());
                return Optional.of(new LoginTab(created, form.host(), releasing(hold, guard), url.get(), stuckTab));
            } catch (RuntimeException ex) {
                log.warn("login tab open failed kind={}", ex.getClass().getSimpleName());
                closeQuietly(browser, created);
                releasing(hold, guard).close();
                return Optional.empty();
            }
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
        return onTab(userId, tab.tab(), connection -> await(connection, progress, Double.NaN))
            .orElseGet(() -> new Judged(LoginStep.UNKNOWN, null, progress));
    }


    /** 로그인 탭을 처음 주소로 캐시와 서비스 워커 없이 다시 연다. 처음 주소를 모르거나 열지 못하면 거짓이다. */
    boolean reopen(Long userId, LoginTab tab) {
        Optional<RunningBrowser> running = tabs.running(userId);
        if (tab.startUrl() == null || running.isEmpty()) {
            return false;
        }
        try (BrowserUsageHandle ignored = usage.open(running.get().browser().id())) {
            load(running.get(), tab.tab(), tab.startUrl());
            return true;
        } catch (RuntimeException ex) {
            log.warn("login tab reopen failed kind={}", ex.getClass().getSimpleName());
            return false;
        }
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
            if (judged.step() != LoginStep.DONE && judged.form() != null && judged.form().timeOrigin() == form.timeOrigin()) {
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


    private boolean dialogOpen(CdpConnection connection) {
        String tab = connectionTabs.get(connection);
        return tab != null && dialogTabs.contains(tab);
    }


    /** 그 탭을 새로 고치고 문서를 다 읽을 때까지 기다린다. 읽지 못하면 거짓이다. */
    public boolean reload(Long userId, String tab) {
        return onTab(userId, tab, connection -> reloadDocument(connection, timing.poll(), timing.limit())).orElse(false);
    }


    /** 로그인 잠금을 놓기 전에 작업 탭을 열어 로그인 화면이 남아 있는지 본다. */
    boolean resumeWork(Long userId, LoginTab tab) {
        if (tab.stuckTab() == null || tab.startUrl() == null) {
            return true;
        }
        return onTab(userId, tab.stuckTab(), connection -> resumeOn(connection, tab, BrowserTabControl::nonPublicAddress))
            .orElse(false);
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
        Optional<RunningBrowser> running = tabs.running(userId);
        if (running.isEmpty()) {
            return true;
        }
        try (BrowserUsageHandle ignored = usage.open(running.get().browser().id())) {
            if (!clear.isEmpty()) {
                try (CdpConnection connection = connector.connect(running.get().cdp(), tab, event -> {
                }, () -> {
                })) {
                    clear(connection, clear);
                } catch (RuntimeException ex) {
                    log.debug("login tab clear failed kind={}", ex.getClass().getSimpleName());
                }
            }
            closeQuietly(running.get(), tab);
            try {
                return targets.list(running.get().cdp()).stream().noneMatch(page -> page.id().equals(tab));
            } catch (RuntimeException ex) {
                log.warn("login tab close check failed kind={}", ex.getClass().getSimpleName());
                return false;
            }
        }
    }


    /**
     * Control Plane 이 다시 뜬 뒤 지킬 진행 기록 없이 남은 로그인 탭을 닫는다(설계 「실패와 일관성」). 판정 식으로 우리가 칸에 넣은 표시가 남은 탭만
     * 닫고, 지금 로그인 잠금이 지키는 탭은 건너뛴다. 던지지 않는다.
     *
     * @return 닫은 탭 수
     */
    public int closeLeftLoginTabs(Long userId) {
        Optional<RunningBrowser> running = tabs.running(userId);
        if (running.isEmpty()) {
            return 0;
        }
        try (BrowserUsageHandle ignored = usage.open(running.get().browser().id())) {
            Set<String> guarded = loginHold.guarded(userId);
            int closed = 0;
            for (CdpTarget page : targets.list(running.get().cdp())) {
                if (!guarded.contains(page.id()) && marked(running.get(), page.id())) {
                    closeQuietly(running.get(), page.id());
                    closed++;
                }
            }
            return closed;
        } catch (RuntimeException ex) {
            log.warn("left login tab sweep failed kind={}", ex.getClass().getSimpleName());
            return 0;
        }
    }


    private boolean marked(RunningBrowser browser, String tab) {
        try (CdpConnection connection = connector.connect(browser.cdp(), tab, event -> {
        }, () -> {
        })) {
            return LoginFormScript.marked(evaluate(connection, isolatedContext(connection), LoginFormScript.EXPRESSION));
        } catch (RuntimeException ex) {
            log.debug("left login tab check failed kind={}", ex.getClass().getSimpleName());
            return false;
        }
    }


    /**
     * 빈 탭에서 캐시와 서비스 워커를 끄고 그 주소로 옮긴 뒤, 판정이 1초 그대로일 때까지 기다린다. 연 문서에 우리 로그인 탭이라는 표시를 남긴다. 값을 넣기 전에
     * Control Plane 이 다시 떠도 기동 뒤 정리가 이 탭을 찾아 닫게 하려는 것이다. 표시를 남기지 못해도 연다.
     */
    private LoginForm load(RunningBrowser browser, String tab, String url) {
        try (CdpConnection connection = connector.connect(browser.cdp(), tab, event -> {
        }, () -> {
        })) {
            connection.send("Network.setCacheDisabled", Map.of("cacheDisabled", true)).join();
            connection.send("Network.setBypassServiceWorker", Map.of("bypass", true)).join();
            connection.send("Page.navigate", Map.of("url", url)).join();
            Judged judged = await(connection, LoginForm.Progress.FRESH, Double.NaN);
            if (judged.form() == null || !https(judged.form().url())) {
                throw new IllegalStateException("login tab did not load");
            }
            try {
                evaluate(connection, isolatedContext(connection), LoginScreenScript.MARK);
            } catch (RuntimeException ex) {
                log.info("login tab mark failed kind={}", ex.getClass().getSimpleName());
            }
            return judged.form();
        }
    }


    /** 새 판정이 이어질 때까지 기다린다. 제출 문서의 단계가 그대로면 더 기다리고, 시간이 다 되면 {@link LoginStep#UNKNOWN} 이다. */
    Judged await(CdpConnection connection, LoginForm.Progress progress, double origin) {
        return await(connection, progress, origin, Double.NaN);
    }


    Judged await(CdpConnection connection, LoginForm.Progress progress, double origin, double staleOrigin) {
        Timing time = timing;
        long deadline = System.nanoTime() + time.limit().toNanos();
        Judged last = null;
        // 마지막으로 읽은 화면이다. 상한을 넘으면 이 화면으로 같은 문서인지 보고 넣은 칸을 비운다
        LoginForm seen = null;
        long since = 0;
        while (System.nanoTime() < deadline) {
            sleep(time.poll());
            if (dialogOpen(connection)) {
                // 닫지 않은 확인 창이 떠 있으면 탭의 스크립트가 멈춰 화면을 읽지 못한다. 기다리지 않고 사람이 할 화면으로 돌려준다
                return new Judged(LoginStep.UNKNOWN, null, progress);
            }
            LoginForm form;
            try {
                form = read(connection);
            } catch (IllegalStateException | CompletionException ex) {
                // 문서가 바뀌는 중이면 격리 공간이 사라진다. 다음 차례에 다시 읽는다. 탭이 닫혀 연결이 끊겼으면(간편 로그인 팝업) 더 기다리지 않는다
                last = null;
                if (!connection.open()) {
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
            Duration needed = step == LoginStep.SETTLED ? time.settled() : time.stable();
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
            log.debug("login form clear failed kind={}", ex.getClass().getSimpleName());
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
            } catch (CompletionException | IllegalStateException ex) {
                log.warn("login tab work failed kind={}", ex.getClass().getSimpleName());
                return Optional.empty();
            }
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


    private void closeQuietly(RunningBrowser browser, String tab) {
        if (tab == null) {
            return;
        }
        try {
            targets.close(browser.cdp(), tab);
        } catch (RuntimeException ex) {
            // 다른 정리가 먼저 닫은 탭을 다시 닫으면 CDP 가 실패로 답한다. 이미 없는 탭이면 닫힌 것이라 경고하지 않는다
            if (gone(browser, tab)) {
                log.debug("login tab already closed");
                return;
            }
            log.warn("login tab close failed kind={}", ex.getClass().getSimpleName());
        }
    }


    private boolean gone(RunningBrowser browser, String tab) {
        try {
            return targets.list(browser.cdp()).stream().noneMatch(page -> page.id().equals(tab));
        } catch (RuntimeException ex) {
            return false;
        }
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


    /** 카드에서 로그인한 뒤 멈춘 작업 탭을 새로 고친다. 로그인 탭에는 손대지 않는다. */
    private static boolean reloadDocument(CdpConnection connection, Duration poll, Duration limit) {
        connection.send("Page.reload", Map.of()).join();
        long deadline = System.nanoTime() + limit.toNanos();
        while (System.nanoTime() < deadline) {
            sleep(poll);
            try {
                JsonNode state = connection.send("Runtime.evaluate", Map.of("expression", "document.readyState", "returnByValue", true)).join();
                if ("complete".equals(state.path("result").path("value").asString(""))) {
                    return true;
                }
            } catch (CompletionException ex) {
                // 새 문서로 바뀌는 중이다. 다음 차례에 다시 본다
                log.debug("reload state read failed kind={}", ex.getClass().getSimpleName());
            }
        }
        return false;
    }


    /** 카드에서 로그인한 뒤 멈춘 작업 탭을 다시 연다. 로그인 탭에는 손대지 않는다. */
    private boolean resumeOn(CdpConnection connection, LoginTab tab, Predicate<String> blocked) {
        LoginForm before = read(connection);
        if (!tab.startUrl().equals(before.url())) {
            // 사람이 다른 화면으로 옮겼으면 입력을 지우지 않는다.
            return workPage(before) && !blocked.test(before.url());
        }
        String url = originalWorkUrl(connection, before).orElse(before.url());
        if (!https(url) || blocked.test(url)) {
            return false;
        }
        connection.send("Network.setCacheDisabled", Map.of("cacheDisabled", true)).join();
        connection.send("Network.setBypassServiceWorker", Map.of("bypass", true)).join();
        JsonNode navigation = connection.send("Page.navigate", Map.of("url", url)).join();
        if (navigation.has("errorText")) {
            return false;
        }
        LoginForm after = await(connection, LoginForm.Progress.FRESH, Double.NaN, before.timeOrigin()).form();
        boolean restoring = !url.equals(before.url());
        return after != null && workPage(after) && !blocked.test(after.url())
            && (!restoring || (sameSite(before.host(), after.host()) && !after.url().equals(before.url())));
    }


    /** 로그인 리디렉션 전 주소는 같은 사이트의 현재 탐색 기록에서만 꺼낸다. 주소의 쿼리를 해석하지 않는다. */
    private static Optional<String> originalWorkUrl(CdpConnection connection, LoginForm before) {
        JsonNode history = connection.send("Page.getNavigationHistory", Map.of()).join();
        int index = history.path("currentIndex").asInt(-1);
        JsonNode entry = history.path("entries").path(index);
        if (!before.url().equals(entry.path("url").asString(""))) {
            return Optional.empty();
        }
        return Optional.of(entry.path("userTypedURL").asString(""))
            .filter(BrowserLoginDriver::https).filter(url -> sameSite(before.host(), WebHosts.host(url)));
    }


    private static boolean sameSite(String firstHost, String nextHost) {
        Optional<String> site = LoginSites.site(firstHost);
        return site.isPresent() && site.equals(LoginSites.site(nextHost));
    }


    private static boolean workPage(LoginForm form) {
        return https(form.url()) && !form.newPassword() && form.count("password") == 0 && form.count("code") == 0;
    }
}
