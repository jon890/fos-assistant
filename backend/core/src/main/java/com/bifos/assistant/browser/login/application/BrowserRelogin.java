package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.application.dto.SavedLoginTarget;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 끊긴 로그인을 저장한 값으로 다시 한다(docs/features/browser/in-chat-login/design.md 의 「PR3 꺼내기 전 확인」, 스펙 REQ4, REQ5).
 *
 * <p>값을 풀기 전에 설계 표의 순서(설정과 key, 쓸 수 있는 줄, 사람 잠금과 진행 중인 카드, 시도 상한, 로그인 화면)로 확인하고, 모두 지나면 카드와 같은
 * 운전기로 Control Plane 이 새로 연 로그인 탭에 넣는다. 로그인 화면인지와 넣을 칸, 끝은 판단 호출이 정하고 경계는 코드가 본다(설계 「PR8 다시 로그인과
 * 기억한 방식」). 간편 로그인 방식을 기억한 사이트는 {@link ProviderRelogin} 이 같은 제공자의 단추를 누른다. 결과에 따라 줄의 상태와 기록을 바꾸고 결과만 돌려준다. 넘기기 닫기, 알림, 대화의 알림 줄은
 * 부르는 쪽({@code connector})이 한다. 트랜잭션 밖에서 부른다. 값과 주소를 로그에 남기지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class BrowserRelogin {

    /** 최근 1시간에 실제로 시도할 수 있는 횟수다(스펙 DECISION9). */
    static final int MAX_ATTEMPTS = 3;
    /** 같은 실행의 시도를 기억하는 시간이다. 시도 상한의 창과 같다. */
    private static final Duration ORIGIN_MEMORY = Duration.ofHours(1);

    private final SavedLogins savedLogins;
    private final BrowserLoginDriver driver;
    private final BrowserOwnership owners;
    private final BrowserLoginHold loginHold;
    private final BrowserSiteBlocks sites;
    private final ReloginGate gate;
    private final BrowserLogins logins;
    private final SavedLoginFill fill;
    private final ProviderRelogin providers;
    private final Clock clock;
    /** 다시 로그인을 시도한 사용자, 사이트, 실행과 그 시각이다. 같은 실행의 두 번째 로그인 화면은 시도하지 않는다(설계 「PR3 꺼내기 전 확인」 의 4). */
    private final Map<String, Instant> origins = new ConcurrentHashMap<>();


    /** 다시 로그인을 해 볼 수 있는 사용자인가. 기능이 꺼졌거나 쓸 수 있는 저장한 로그인이 없으면 거짓이다. DB 만 본다. */
    public boolean possible(Long userId) {
        return savedLogins.anyReady(userId);
    }


    /**
     * 그 탭의 로그인을 저장한 값으로 다시 한다. 같은 사용자와 사이트의 시도가 돌고 있으면 새로 돌지 않고 그 결과를 기다린다. 결과의 {@code tab} 이
     * 있으면 부르는 쪽이 {@link BrowserLogins#adopt} 로 카드에 넘기거나 {@link #discard} 로 닫는다. 던지지 않는다.
     *
     * @param tab 넘기기가 남긴 탭. 부르는 쪽이 그 실행의 탭인지 이미 확인했다
     * @param originExecutionId 그 넘기기의 실행. 없으면 null 이다
     */
    public Relogin attempt(Long userId, String tab, Long originExecutionId) {
        return attempt(userId, tab, originExecutionId, true);
    }


    /**
     * {@link #attempt(Long, String, Long)} 와 같고, 판단 실행을 도는 실행의 자식으로 셀지 정한다. 승인 뒤 주문서 채우기처럼 실행 밖에서 부르면 거짓이다.
     *
     * @param inRun 플러그인 호출이나 MCP 호출처럼 그 실행이 도는 동안 부르는가
     */
    public Relogin attempt(Long userId, String tab, Long originExecutionId, boolean inRun) {
        try {
            return attemptChecked(userId, tab, originExecutionId, inRun);
        } catch (RuntimeException ex) {
            log.warn("relogin failed before trying kind={}", ex.getClass().getSimpleName());
            return Relogin.skipped("");
        }
    }


    private Relogin attemptChecked(Long userId, String tab, Long originExecutionId, boolean inRun) {
        if (!savedLogins.available() || owners.human(userId)) {
            return Relogin.skipped("");
        }
        Optional<LoginForm> read = driver.inspect(userId, tab);
        if (read.isEmpty()) {
            return Relogin.skipped("");
        }
        LoginForm form = read.get();
        String site = LoginSites.site(form.host()).orElse(form.host());
        Optional<SavedLoginTarget> target = savedLogins.target(userId, site);
        if (target.isEmpty()) {
            return Relogin.skipped(site);
        }
        CompletableFuture<Relogin> mine = new CompletableFuture<>();
        Optional<CompletableFuture<Relogin>> seat = gate.seat(userId, site, mine, () -> !owners.human(userId) && !loginHold.held(userId));
        if (seat.isEmpty()) {
            return Relogin.skipped(site);
        }
        if (seat.get() != mine) {
            return waitOther(seat.get(), site);
        }
        Relogin result = Relogin.skipped(site);
        try {
            // 자리를 잡기 전에 읽은 줄은 그사이 다른 실행의 시도로 바뀌었을 수 있다. 자리를 잡은 뒤 다시 읽어 상한과 상태를 판정한다(rule-68)
            Optional<SavedLoginTarget> seatedTarget = savedLogins.target(userId, site);
            if (seatedTarget.isPresent()) {
                result = seated(userId, tab, originExecutionId, inRun, form, site, seatedTarget.get());
            }
            return result;
        } finally {
            mine.complete(result);
            gate.leave(userId, site, mine);
        }
    }


    private Relogin seated(Long userId, String tab, Long origin, boolean inRun, LoginForm form, String site, SavedLoginTarget target) {
        Instant now = clock.instant();
        origins.values().removeIf(at -> at.isBefore(now.minus(ORIGIN_MEMORY)));
        String originKey = origin == null ? null : userId + ":" + site + ":" + origin;
        if ((originKey != null && origins.containsKey(originKey)) || target.recentAttempts() >= MAX_ATTEMPTS) {
            savedLogins.record(userId, site, SavedLoginEvent.FAILED, SavedLoginReason.RATE_LIMITED);
            return Relogin.skipped(site);
        }
        boolean blockedSite = sites.loginForUser(userId).test(form.url());
        if (blockedSite || !form.https() || !form.host().equals(target.loginHost())) {
            // 경계가 어긋났다. 모델 판단과 상관없이 막는다
            SavedLoginReason reason = blockedSite ? SavedLoginReason.SITE_BLOCKED : SavedLoginReason.NOT_LOGIN_PAGE;
            savedLogins.record(userId, site, SavedLoginEvent.BLOCKED, reason);
            return Relogin.blocked(site, reason, !blockedSite);
        }
        LoginEntry entry = new LoginEntry(userId, now);
        entry.site = site;
        entry.judgeOrigin = origin;
        entry.originExecutionId = origin;
        entry.child = inRun;
        entry.progress = driver.progress(userId, target.loginHost(), Optional.empty(), 0, Set.of());
        if (target.method() != null && target.method().providerSite() == null) {
            // 제공자 등록 도메인 없이 기억한 옛 방식이다. 판단이 같은 제공자 단추를 찾게 그 글을 맥락으로 준다(설계 DECISION41)
            entry.remembered = target.method().label();
        }
        // 값을 풀기 전에 멈춘 탭이 로그인 화면인지 판단한다(설계 「PR8 다시 로그인과 기억한 방식」)
        Optional<JudgeSlot.Result> judged = fill.judgeNow(entry, tab);
        LoginJudgment judgment = judged.map(JudgeSlot.Result::judgment).orElse(null);
        if (judgment == null) {
            return Relogin.skipped(site);
        }
        if (!judgment.login()) {
            // 경계는 맞는데 판단만 로그인 화면이 아니라고 본다. 모델이 틀릴 때마다 보안 알림이 쌓이지 않게 알리지 않는다
            savedLogins.record(userId, site, SavedLoginEvent.FAILED, SavedLoginReason.JUDGED_NOT_LOGIN);
            return new Relogin(ReloginOutcome.FAILED, SavedLoginReason.JUDGED_NOT_LOGIN, false, site, LoginStep.NOT_LOGIN, null, null);
        }
        if ((judgment.stage() != JudgeStage.CREDENTIALS && judgment.stage() != JudgeStage.WRONG) || judgment.captcha() != null) {
            // 인증번호, 승인, 보안문자처럼 사람이 풀어야 하는 로그인 화면이다. 아이디 칸과 함께 보안문자가 있어도 같다(스펙 REQ5). 꺼내지 않고 카드로 간다
            return Relogin.skipped(site);
        }
        Runnable started = () -> {
            if (originKey != null) {
                origins.put(originKey, now);
            }
        };
        if (target.method() != null) {
            // 기억한 간편 로그인 방식으로 같은 제공자의 단추를 누른다(설계 「PR8 다시 로그인과 기억한 방식」)
            return providers.attempt(entry, tab, target, judged.get(), started);
        }
        if (judgment.username() == null && judgment.password() == null) {
            return Relogin.skipped(site);
        }
        started.run();
        savedLogins.markAttempt(userId, site);
        return drive(entry, tab, target.loginHost(), origin);
    }


    /** 새 로그인 탭을 열어 판단이 고른 칸에 저장한 값을 넣고 결과 표대로 기록한다. 카드가 이어받을 결과면 진행 기록을 맡긴다. */
    private Relogin drive(LoginEntry entry, String tab, String loginHost, Long origin) {
        Long userId = entry.userId;
        String site = entry.site;
        Optional<LoginTab> opened = driver.open(userId, tab);
        if (opened.isEmpty()) {
            record(userId, site, SavedLoginEvent.FAILED, SavedLoginReason.TIMEOUT);
            return new Relogin(ReloginOutcome.FAILED, SavedLoginReason.TIMEOUT, false, site, LoginStep.UNKNOWN, null, null);
        }
        entry.tab = opened.get();
        if (!entry.tab.loginHost().equals(loginHost)) {
            // 새 로그인 탭이 저장한 로그인 호스트 밖으로 옮겨 갔다. 값을 풀지 않는다(설계 DECISION20)
            logins.discard(entry);
            record(userId, site, SavedLoginEvent.BLOCKED, SavedLoginReason.NOT_LOGIN_PAGE);
            return Relogin.blocked(site, SavedLoginReason.NOT_LOGIN_PAGE, true);
        }
        entry.progress = driver.progress(userId, entry.tab.loginHost(), Optional.empty(), 0, Set.of());
        Judged last;
        try {
            last = fill.fillAll(entry, origin);
        } catch (RuntimeException ex) {
            log.warn("relogin fill failed site={} kind={}", site, ex.getClass().getSimpleName());
            logins.discard(entry);
            record(userId, site, SavedLoginEvent.FAILED, SavedLoginReason.TIMEOUT);
            return new Relogin(ReloginOutcome.FAILED, SavedLoginReason.TIMEOUT, false, site, LoginStep.UNKNOWN, null, null);
        }
        entry.step = last.step();
        if (entry.submits == 0 && last.step() == LoginStep.NOT_LOGIN) {
            // 같은 주소로 새로 연 탭이 제출 전부터 로그인 화면이 아니다. 멈춘 탭이 로그인 전 옛 화면일 수 있다. 값을 풀지 않았으므로 실패로 기록하지 않고,
            // 로그인됐는지는 코드가 정하지 않는다. 에이전트 도구는 로그인 탭을 닫고 멈춘 탭을 새로 고쳐 모델이 화면으로 판단하게 하고, 그 밖의
            // 부르는 쪽은 지금처럼 카드가 로그인 탭을 이어받는다
            log.info("relogin found no login screen site={}", site);
            logins.park(entry);
            return new Relogin(ReloginOutcome.NO_LOGIN_SCREEN, null, false, site, LoginStep.UNKNOWN, last.progress(), entry.tab);
        }
        SavedLoginReason reason = fill.result(userId, site, last);
        if (last.step() == LoginStep.DONE) {
            logins.discard(entry);
            log.info("relogin finished site={}", site);
            return new Relogin(ReloginOutcome.DONE, null, false, site, LoginStep.DONE, last.progress(), null);
        }
        log.info("relogin needs a person site={} step={} reason={}", site, last.step(), reason.code());
        logins.park(entry);
        return new Relogin(ReloginOutcome.FAILED, reason, false, site, last.step(), last.progress(), entry.tab);
    }


    /** 다른 부르는 쪽이 같은 사이트로 돌린 시도를 기다린다. 로그인 탭은 그쪽이 갖는다. */
    private static Relogin waitOther(CompletableFuture<Relogin> other, String site) {
        try {
            return other.join().withoutTab();
        } catch (CompletionException ex) {
            return Relogin.skipped(site);
        }
    }


    /** 다시 로그인한 뒤 멈춘 탭을 새로 고친다. 에이전트 도구가 같은 탭을 다시 읽기 전에 쓴다. 던지지 않는다. */
    public void reload(Long userId, String tab) {
        try {
            driver.reload(userId, tab);
        } catch (RuntimeException ex) {
            log.warn("relogin reload failed kind={}", ex.getClass().getSimpleName());
        }
    }


    /** 카드가 이어받지 않는 결과의 로그인 탭을 칸을 비운 뒤 닫고 잠금을 놓는다. 던지지 않는다. */
    public void discard(Long userId, Relogin result) {
        if (result.tab() != null) {
            logins.dispose(userId, result.tab());
        }
    }


    private void record(Long userId, String site, SavedLoginEvent kind, SavedLoginReason reason) {
        fill.record(userId, site, kind, reason);
    }
}
