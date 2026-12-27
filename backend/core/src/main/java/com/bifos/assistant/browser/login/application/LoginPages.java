package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.browser.login.application.dto.LoginJudgeAsk;
import com.bifos.assistant.browser.login.application.dto.LoginPage;
import com.bifos.assistant.browser.login.application.dto.LoginScreenCheck;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.JudgeQuestion;
import com.bifos.assistant.browser.login.domain.type.ScreenVerdict;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.FailureCause;
import com.bifos.assistant.shared.util.Sha256;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 에이전트 브라우저 도구가 쓰는 탭이 로그인 화면인지 정한다(docs/features/browser/in-chat-login/design.md 의 「PR9 비서의 로그인 알림」, 「PR9 비서
 * 도구 거절」, 설계 DECISION43, DECISION44).
 *
 * <p>{@link #screen} 은 그 탭의 화면 요약을 모델 판단({@link LoginJudge})에 한 번 보인다. 같은 화면(사용자, 탭, 요약 지문)의 판단은 {@link #JUDGED_FOR}
 * 동안 기억하고, 한 루트 실행과 그 자식에서 판단은 {@link #MAX_JUDGES_PER_RUN} 번까지다. 판단 실패는 기억하지 않아 다음 호출이 다시 판단한다. 같은
 * 화면의 판단이 돌고 있으면 그 결과를 기다린다. 카드 로그인이 방금 끝을 본 화면이면 판단하지 않고 로그인 화면이 아니라고 답한다. 기억과 호출 수는 JVM 메모리에 두고, 부를 때 오래된 항목을 지운다. 화면 요약에는 입력 칸의 값이
 * 없고, 판단은 값을 넣지 않고 카드를 낼지와 조작을 막을지만 정한다(스펙 DECISION65 의 2026-12-04 개정).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginPages {

    /** 같은 화면의 판단을 기억하는 시간이다. */
    static final Duration JUDGED_FOR = Duration.ofMinutes(10);
    /** 한 루트 실행에서 부르는 판단의 상한이다. 한 실행의 모델 호출 비용을 묶는다. */
    static final int MAX_JUDGES_PER_RUN = 30;
    /** 루트 실행의 호출 수를 마지막 호출 뒤 남기는 시간이다. */
    static final Duration RUN_KEPT_FOR = Duration.ofHours(1);
    /** 같은 화면을 판단하는 다른 호출을 기다리는 상한이다. 판단 실행의 상한(20초)보다 조금 길다. */
    private static final Duration WAIT = Duration.ofSeconds(25);

    private final BrowserLoginDriver driver;
    private final LoginScreens elements;
    private final LoginJudge judge;
    private final Clock clock;
    /** 같은 화면의 판단 결과다. 실패는 넣지 않는다. */
    private final Map<String, Remembered> judged = new ConcurrentHashMap<>();
    /** 지금 돌고 있는 같은 화면의 판단이다. */
    private final Map<String, CompletableFuture<Seen>> running = new ConcurrentHashMap<>();
    /** 루트 실행마다 부른 판단 수다. */
    private final Map<Long, RunCalls> calls = new ConcurrentHashMap<>();
    /** 입력값 확인은 읽기와 조작 가운데 어느 쪽의 호출 예산도 빼앗지 않는다. */
    private final Map<Long, RunCalls> fieldCalls = new ConcurrentHashMap<>();
    private final Map<String, ReadableFields> fieldJudgments = new ConcurrentHashMap<>();


    /**
     * 판단 하나의 답이다. 막힘은 화면이 그 뒤 바뀌어도 도구가 카드 요청까지 넘길 수 있게 함께 돌려준다.
     *
     * @param settledNotLogin 넘어가는 중이 아니고 로그인 화면이 아니라는 답인가. 같은 화면을 막던 판단을 바꿀 수 있다
     */
    private record Seen(ScreenVerdict verdict, boolean siteBlocked, boolean entrance, boolean signedIn, boolean settledNotLogin) {

        private static Seen of(ScreenVerdict verdict) {
            return new Seen(verdict, false, false, false, false);
        }
    }

    private record Remembered(Seen seen, Instant at) {
    }

    private record RunCalls(int count, Instant lastAt) {
    }

    private record ReadableFields(Set<String> refs, Instant at) {
    }


    /**
     * 비서가 쓰는 탭이 로그인 화면인지 본다. 판단 실행이 Hermes 를 기다리므로 트랜잭션 밖에서 부른다.
     *
     * @param originExecutionId 도구를 부른 실행. 판단 실행을 이 실행 아래에 둔다
     * @param rootExecutionId 그 실행의 루트 실행. 판단 상한을 센다. 없으면 {@code originExecutionId} 로 센다
     * @param httpsOnly 참이면 최상위 화면이 {@code https} 가 아닐 때 판단하지 않고 {@link ScreenVerdict#NOT_HTTPS} 다. 알림 도구가 쓴다
     * @throws ApiException 사람이 카드로 브라우저를 넘겨받아 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     */
    public LoginScreenCheck screen(BrowserKey browserKey, Long originExecutionId, Long rootExecutionId, String tab, boolean httpsOnly) {
        return screen(browserKey, originExecutionId, rootExecutionId, tab, httpsOnly, List.of());
    }


    /**
     * {@link #screen(BrowserKey, Long, Long, String, boolean)} 와 같고, 화면 조작 도구가 노리는 요소({@code refs}, 읽기 식의 요소 번호)를 화면 요약에 꼭 담는다.
     * 대상이 기본 요약에 이미 들어 있으면 요약이 같아 같은 화면의 판단을 다시 쓴다(설계 「PR9 비서 도구 거절」).
     */
    public LoginScreenCheck screen(BrowserKey browserKey, Long originExecutionId, Long rootExecutionId, String tab, boolean httpsOnly, List<String> refs) {
        return screen(browserKey, originExecutionId, rootExecutionId, tab, httpsOnly, refs, false);
    }


    /** {@link #screen(BrowserKey, Long, Long, String, boolean, List)} 와 같고, 비서가 로그인 카드를 요청한 일인지 판단 맥락에 보탠다. */
    public LoginScreenCheck screenForLoginRequest(BrowserKey browserKey, Long originExecutionId, Long rootExecutionId, String tab, boolean httpsOnly) {
        return screen(browserKey, originExecutionId, rootExecutionId, tab, httpsOnly, List.of(), true);
    }


    /** 화면 조작 대상과 로그인 요청 맥락을 함께 요약에 넣는다. */
    public LoginScreenCheck screen(BrowserKey browserKey, Long originExecutionId, Long rootExecutionId, String tab, boolean httpsOnly, List<String> refs,
        boolean loginRequested) {
        Optional<LoginScreenDigest> read;
        try {
            read = elements.digest(browserKey, tab, refs);
        } catch (ApiException ex) {
            if (ex.code() == ErrorCode.BROWSER_HUMAN_HELD) {
                throw ex;
            }
            return LoginScreenCheck.UNREADABLE;
        } catch (RuntimeException ex) {
            log.debug("login screen read failed cause={}", FailureCause.trace(ex));
            return LoginScreenCheck.UNREADABLE;
        }
        if (read.isEmpty()) {
            return LoginScreenCheck.UNREADABLE;
        }
        LoginScreenDigest digest = read.get();
        if (BrowserTabControl.nonPublicAddress(digest.url())) {
            // 공개 웹이 아닌 화면의 글은 판단 실행에 보내지 않는다. 주소도 돌려주지 않는다
            return new LoginScreenCheck(ScreenVerdict.BLOCKED, "", false, "");
        }
        String site = LoginSites.site(digest.host()).orElse(digest.host());
        if (httpsOnly && !digest.https()) {
            return new LoginScreenCheck(ScreenVerdict.NOT_HTTPS, digest.url(), false, site);
        }
        if (!digest.https() && digest.timeOrigin() == 0) {
            // 앞 이미지가 HTTP 읽기를 거절하면 주소만 남긴 요약은 판단에 보내지 않는다
            return LoginScreenCheck.UNREADABLE;
        }
        Seen seen = verdict(browserKey, originExecutionId, Objects.requireNonNullElse(rootExecutionId, originExecutionId), tab, digest, site,
            loginRequested);
        return new LoginScreenCheck(seen.verdict(), digest.url(), digest.https(), site, seen.siteBlocked(), seen.entrance(), seen.signedIn());
    }


    /** 입력값과 한 번에 읽은 값 없는 요약을 판단한다. 그 사이 바뀐 화면으로 다시 판단하면 읽어 둔 값이 로그인 화면의 것인지 알 수 없다. */
    public Set<String> readableFields(BrowserKey browserKey, Long originExecutionId, Long rootExecutionId, ScreenRead screen) {
        if (originExecutionId == null || screen.loginContext() == null || BrowserTabControl.nonPublicAddress(screen.documentUrl())) {
            return Set.of();
        }
        try {
            LoginScreenDigest digest = LoginReads.screenValue(screen.loginContext(), true);
            // 요약의 주소는 쿼리와 # 뒤를 뺀 주소다. Chrome 은 | 와 {} 를 그대로 두어 URI 로 읽을 수 없으므로 글자로 비교한다
            if (digest.timeOrigin() <= 0 || digest.timeOrigin() != Double.parseDouble(screen.documentOpened())
                || !digest.url().equals(screen.documentUrl().split("[?#]", 2)[0]) || digest.elements().isEmpty()) {
                return Set.of();
            }
            var fields = screen.loginContext().path("fields");
            Optional<String> fitted = judge.fieldInput(digest, fields);
            if (fitted.isEmpty()) {
                return Set.of();
            }
            String input = fitted.get();
            String key = browserKey.userId() + "\n" + screen.tabId() + "\n" + digest.timeOrigin() + "\n" + Sha256.hex(input);
            Instant now = clock.instant();
            prune(now);
            ReadableFields cached = fieldJudgments.get(key);
            if (cached != null) {
                return cached.refs();
            }
            if (!take(fieldCalls, Objects.requireNonNullElse(rootExecutionId, originExecutionId), now)) {
                return Set.of();
            }
            return judge.readableFields(browserKey.userId(), originExecutionId, input, fields).map(refs -> {
                fieldJudgments.put(key, new ReadableFields(refs, clock.instant()));
                return refs;
            }).orElseGet(Set::of);
        } catch (RuntimeException ignored) {
            return Set.of();
        }
    }


    private Seen verdict(BrowserKey browserKey, Long originExecutionId, Long rootExecutionId, String tab, LoginScreenDigest digest, String site, boolean loginRequested) {
        Instant now = clock.instant();
        prune(now);
        if (!loginRequested && elements.justEnded(browserKey.userId(), digest, now)) {
            // 방금 그 로그인의 끝을 이 화면에서 봤다. 이어 가는 실행이 같은 화면을 처음 본 화면으로 다시 판단하지 않는다. 비서가 로그인이 필요하다고 직접
            // 알렸으면 앞의 끝 판단이 틀렸을 수 있어 다시 판단한다
            log.info("login screen judge skipped reason=just_ended site={}", site);
            return Seen.of(ScreenVerdict.NOT_LOGIN);
        }
        String key = key(browserKey.userId(), tab, loginRequested, digest);
        Remembered known = judged.get(key);
        if (known != null) {
            if (loginRequested) {
                release(browserKey, tab, digest, known.seen());
            }
            return known.seen();
        }
        CompletableFuture<Seen> mine = new CompletableFuture<>();
        CompletableFuture<Seen> other = running.putIfAbsent(key, mine);
        if (other != null) {
            return await(other);
        }
        Seen seen = Seen.of(ScreenVerdict.FAILED);
        try {
            if (!take(calls, rootExecutionId, now)) {
                seen = Seen.of(ScreenVerdict.LIMIT);
            } else {
                LoginJudgeAsk ask = new LoginJudgeAsk(browserKey.userId(), originExecutionId, true, JudgeQuestion.FIRST, site, null, null, false, null, List.of());
                Optional<LoginJudgment> judgment = judge.judgeScreen(loginRequested ? ask.withLoginRequested().withPageErrorAsked() : ask, digest);
                if (judgment.isPresent()) {
                    LoginJudgment read = judgment.get();
                    boolean siteBlocked = read.login() && read.blocked();
                    // 로그인했다는 답이면 오류 페이지로 읽지 않는다. 사이트가 로그인을 막은 화면도 오류 문구와 상관없이 카드로 넘긴다
                    boolean pageError = loginRequested && read.login() && !siteBlocked && !read.flow().done() && read.flow().pageError();
                    // 입구만 있는 화면에 카드를 띄우면 사람이 넣을 칸이 없다. 비서가 눌러 들어간다
                    boolean notOpened = loginRequested && (read.unopened() || read.entrance());
                    ScreenVerdict verdict = pageError ? ScreenVerdict.PAGE_ERROR : notOpened ? ScreenVerdict.NOT_OPENED
                        : read.login() ? ScreenVerdict.LOGIN : ScreenVerdict.NOT_LOGIN;
                    boolean signedIn = !read.login() && read.flow().done() && !read.flow().moving();
                    seen = new Seen(verdict, siteBlocked, loginRequested && read.entrance(), signedIn, !read.login() && !read.flow().moving());
                    judged.put(key, new Remembered(seen, clock.instant()));
                    if (loginRequested) {
                        release(browserKey, tab, digest, seen);
                    }
                    // 카드가 그려지기 전에 그 판단이 본 문서의 공개 표시를 읽기 시작한다. 입력 칸 수로는 제외하지 않는다
                    if (seen.verdict() != ScreenVerdict.PAGE_ERROR && digest.https() && readable(read)) {
                        driver.noteJudgedScreen(browserKey, tab, site, digest.host(), read);
                    }
                }
            }
        } catch (RuntimeException ex) {
            log.warn("login screen judge failed cause={}", FailureCause.trace(ex));
        } finally {
            mine.complete(seen);
            running.remove(key, mine);
        }
        return seen;
    }


    /**
     * 그 탭의 지금 화면을 앞에서 판단한 모델이 사이트가 로그인을 막았다고 보았는가. 카드를 청한 쪽이 판단 결과를
     * 넘기지 못한 때(읽기 도구가 먼저 판단한 화면)에 새 카드에 남길 막힘을 찾는다
     * (docs/features/browser/login-card-reopen/design.md 의 "사이트가 막은 카드"). 모델을 부르지 않는다. 판단한 적이 없거나, 화면이 그 뒤 바뀌었거나, 읽지
     * 못하면 거짓이다.
     *
     * @param site 카드의 사이트. 탭이 다른 사이트로 옮겨 갔으면 거짓이다. null 이면 보지 않는다
     */
    public boolean siteBlocked(BrowserKey browserKey, String tab, String site) {
        try {
            return elements.digest(browserKey, tab, List.of())
                .filter(digest -> site == null || site.equals(LoginSites.site(digest.host()).orElse(digest.host())))
                .filter(digest -> remembersBlocked(key(browserKey.userId(), tab, true, digest)) || remembersBlocked(key(browserKey.userId(), tab, false, digest)))
                .isPresent();
        } catch (RuntimeException ex) {
            log.debug("login screen read failed cause={}", FailureCause.trace(ex));
            return false;
        }
    }


    private boolean remembersBlocked(String key) {
        Remembered known = judged.get(key);
        return known != null && known.seen().siteBlocked() && !known.at().isBefore(clock.instant().minus(JUDGED_FOR));
    }


    /** 로그인 요청의 판단이 로그인 화면이 아니라고 했으면, 같은 화면을 로그인 화면으로 본 판단을 바꾼다. 그대로 두면 비서의 조작이 계속 막힌다. */
    private void release(BrowserKey browserKey, String tab, LoginScreenDigest digest, Seen requested) {
        if (requested.settledNotLogin()) {
            judged.computeIfPresent(key(browserKey.userId(), tab, false, digest), (same, before) -> before.seen().verdict() == ScreenVerdict.LOGIN
                ? new Remembered(Seen.of(ScreenVerdict.NOT_LOGIN), clock.instant()) : before);
        }
    }


    private static String key(Long userId, String tab, boolean loginRequested, LoginScreenDigest digest) {
        return userId + "\n" + tab + "\n" + loginRequested + "\n" + digest.fingerprint();
    }


    /** 기억한 판단과 호출 수를 모두 비운다. 통합 테스트가 테스트마다 앞 테스트의 기억을 지우려고 부른다. */
    public void clear() {
        judged.clear();
        calls.clear();
        fieldCalls.clear();
        fieldJudgments.clear();
    }


    /** 그 루트 실행의 판단 하나를 센다. 상한에 닿았으면 세지 않고 거짓이다. */
    private static boolean take(Map<Long, RunCalls> calls, Long rootExecutionId, Instant now) {
        boolean[] taken = {false};
        calls.compute(rootExecutionId, (id, before) -> {
            int count = before == null ? 0 : before.count();
            if (count >= MAX_JUDGES_PER_RUN) {
                return new RunCalls(count, now);
            }
            taken[0] = true;
            return new RunCalls(count + 1, now);
        });
        return taken[0];
    }


    private static Seen await(CompletableFuture<Seen> other) {
        try {
            return other.get(WAIT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return Seen.of(ScreenVerdict.FAILED);
        } catch (ExecutionException | TimeoutException ex) {
            return Seen.of(ScreenVerdict.FAILED);
        }
    }


    private void prune(Instant now) {
        judged.values().removeIf(remembered -> !remembered.at().plus(JUDGED_FOR).isAfter(now));
        calls.values().removeIf(run -> !run.lastAt().plus(RUN_KEPT_FOR).isAfter(now));
        fieldCalls.values().removeIf(run -> !run.lastAt().plus(RUN_KEPT_FOR).isAfter(now));
        fieldJudgments.values().removeIf(result -> !result.at().plus(JUDGED_FOR).isAfter(now));
    }


    /**
     * 막 연 탭이 자리를 잡을 때까지 기다린 뒤 지금 주소다. 로그인 화면인지는 {@link #screen} 이 정한다. 읽지 못하면 빈 값이다. 사이트 연결이 쓴다(chat-service-connection 설계
     * 「PR2 연결 도구」 의 3). 던지지 않는다.
     */
    public Optional<LoginPage> settle(BrowserKey browserKey, String tab) {
        return judged(() -> driver.settle(browserKey, tab));
    }


    /** 그 탭의 지금 주소다. 기다리지 않는다. 읽지 못하면 빈 값이다. 던지지 않는다. */
    public Optional<LoginPage> read(BrowserKey browserKey, String tab) {
        return judged(() -> driver.inspect(browserKey, tab));
    }


    private static Optional<LoginPage> judged(Supplier<Optional<LoginForm>> reading) {
        try {
            return reading.get().filter(form -> form != null && !form.url().isEmpty())
                .map(form -> new LoginPage(form.url(), form.host()));
        } catch (RuntimeException ex) {
            log.debug("login page read failed cause={}", FailureCause.trace(ex));
            return Optional.empty();
        }
    }


    /**
     * 그 판단이 본 최상위 문서에서 공개 이름과 파비콘을 읽어도 되는가. 입력 칸 수로 제외하지 않는다. 기존 판단이 로그인 화면으로 본 문서만 읽고, 로그인됐거나
     * 계정이 보이는 화면은 읽지 않는다.
     */
    static boolean readable(LoginJudgment judgment) {
        if (judgment == null || !judgment.login() || judgment.stage() == null) {
            return false;
        }
        LoginJudgment.Flow flow = judgment.flow();
        if (flow != null && (flow.done() || flow.moving())) {
            return false;
        }
        if (judgment.accounts() != null && !judgment.accounts().isEmpty()) {
            return false;
        }
        return switch (judgment.stage()) {
            case DONE, KEEP_ASK, ACCOUNT -> false;
            default -> true;
        };
    }
}
