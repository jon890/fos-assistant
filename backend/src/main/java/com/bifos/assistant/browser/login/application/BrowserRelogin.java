package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.application.BrowserLoginHold;
import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.application.dto.SavedLoginTarget;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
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
 * 운전기로 Control Plane 이 새로 연 로그인 탭에 넣는다. 결과에 따라 줄의 상태와 기록을 바꾸고 결과만 돌려준다. 넘기기 닫기, 알림, 대화의 알림 줄은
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
    /** 한 시도 안에서 넣고 제출하는 단계의 상한이다. 아이디를 먼저 받는 사이트는 두 번 넣는다. */
    private static final int MAX_FILLS = 3;

    private final SavedLogins savedLogins;
    private final BrowserLoginDriver driver;
    private final BrowserHumanHold humans;
    private final BrowserLoginHold loginHold;
    private final BrowserSiteBlocks sites;
    private final ReloginGate gate;
    private final BrowserLogins logins;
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
        try {
            return attemptChecked(userId, tab, originExecutionId);
        } catch (RuntimeException ex) {
            log.warn("relogin failed before trying kind={}", ex.getClass().getSimpleName());
            return Relogin.skipped("");
        }
    }


    private Relogin attemptChecked(Long userId, String tab, Long originExecutionId) {
        if (!savedLogins.available() || humans.held(userId)) {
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
        Optional<CompletableFuture<Relogin>> seat = gate.seat(userId, site, mine, () -> !humans.held(userId) && !loginHold.held(userId));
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
                result = seated(userId, tab, originExecutionId, form, site, seatedTarget.get());
            }
            return result;
        } finally {
            mine.complete(result);
            gate.leave(userId, site, mine);
        }
    }


    private Relogin seated(Long userId, String tab, Long origin, LoginForm form, String site, SavedLoginTarget target) {
        Instant now = clock.instant();
        origins.values().removeIf(at -> at.isBefore(now.minus(ORIGIN_MEMORY)));
        String originKey = origin == null ? null : userId + ":" + site + ":" + origin;
        if ((originKey != null && origins.containsKey(originKey)) || target.recentAttempts() >= MAX_ATTEMPTS) {
            savedLogins.record(userId, site, SavedLoginEvent.FAILED, SavedLoginReason.RATE_LIMITED);
            return Relogin.skipped(site);
        }
        boolean blockedSite = sites.loginForUser(userId).test(form.url());
        // 저장한 로그인 호스트를 기준으로 판정해야 그 호스트 밖의 화면이 로그인 화면이 아닌 것(DONE)으로 읽힌다
        LoginStep step = form.step(new LoginForm.Progress(target.loginHost(), Optional.empty(), 0, Set.of(), blockedSite));
        if (step == LoginStep.UNKNOWN || step == LoginStep.CODE) {
            // 보안문자나 인증번호처럼 사람이 풀어야 하는 로그인 화면이다. 꺼내지 않고 카드로 간다
            return Relogin.skipped(site);
        }
        if (blockedSite || !form.https() || !form.host().equals(target.loginHost())
            || (step != LoginStep.CREDENTIALS && step != LoginStep.USERNAME)) {
            SavedLoginReason reason = blockedSite ? SavedLoginReason.SITE_BLOCKED : SavedLoginReason.NOT_LOGIN_PAGE;
            savedLogins.record(userId, site, SavedLoginEvent.BLOCKED, reason);
            return Relogin.blocked(site, reason, !blockedSite);
        }
        if (originKey != null) {
            origins.put(originKey, now);
        }
        savedLogins.markAttempt(userId, site);
        return drive(userId, tab, site, target.loginHost(), origin);
    }


    /** 새 로그인 탭을 열어 저장한 값을 넣고 결과 표대로 기록한다. */
    private Relogin drive(Long userId, String tab, String site, String loginHost, Long origin) {
        Optional<LoginTab> opened = driver.open(userId, tab);
        if (opened.isEmpty()) {
            record(userId, site, SavedLoginEvent.FAILED, SavedLoginReason.TIMEOUT);
            return new Relogin(ReloginOutcome.FAILED, SavedLoginReason.TIMEOUT, false, site, LoginStep.UNKNOWN, null, null);
        }
        LoginTab loginTab = opened.get();
        if (!loginTab.loginHost().equals(loginHost)) {
            // 새 로그인 탭이 저장한 로그인 호스트 밖으로 옮겨 갔다. 값을 풀지 않는다(설계 DECISION20)
            close(userId, loginTab);
            record(userId, site, SavedLoginEvent.BLOCKED, SavedLoginReason.NOT_LOGIN_PAGE);
            return Relogin.blocked(site, SavedLoginReason.NOT_LOGIN_PAGE, true);
        }
        Judged last;
        try {
            last = fillAll(userId, loginTab, site, origin);
        } catch (RuntimeException ex) {
            log.warn("relogin fill failed site={} kind={}", site, ex.getClass().getSimpleName());
            close(userId, loginTab);
            record(userId, site, SavedLoginEvent.FAILED, SavedLoginReason.TIMEOUT);
            return new Relogin(ReloginOutcome.FAILED, SavedLoginReason.TIMEOUT, false, site, LoginStep.UNKNOWN, null, null);
        }
        if (last.step() == LoginStep.DONE) {
            close(userId, loginTab);
            record(userId, site, SavedLoginEvent.USED, null);
            log.info("relogin finished site={}", site);
            return new Relogin(ReloginOutcome.DONE, null, false, site, LoginStep.DONE, last.progress(), null);
        }
        SavedLoginReason reason = last.step() != LoginStep.WRONG ? SavedLoginReason.NEEDS_HUMAN
            : last.form() != null && last.form().sureWrong(last.progress()) ? SavedLoginReason.WRONG_PASSWORD : SavedLoginReason.WRONG_UNSURE;
        record(userId, site, SavedLoginEvent.FAILED, reason);
        log.info("relogin needs a person site={} step={} reason={}", site, last.step(), reason.code());
        return new Relogin(ReloginOutcome.FAILED, reason, false, site, last.step(), last.progress(), loginTab);
    }


    /**
     * 단계가 아이디나 아이디·비밀번호면 넣고 제출하기를 되풀이한다. 비밀번호만 받는 화면에는 같은 시도에서 아이디를 넣었을 때만 넣는다(설계 DECISION4).
     * 값은 넣을 때마다 풀고 바로 지운다.
     */
    private Judged fillAll(Long userId, LoginTab loginTab, String site, Long origin) {
        LoginForm.Progress progress = driver.progress(userId, loginTab.loginHost(), Optional.empty(), 0, Set.of());
        Judged judged = driver.judge(userId, loginTab, progress);
        boolean usernameFilled = false;
        for (int i = 0; i < MAX_FILLS && judged.form() != null; i++) {
            LoginStep step = judged.step();
            List<String> fields = judged.form().cardFields(step);
            boolean fillable = step == LoginStep.USERNAME || step == LoginStep.CREDENTIALS && (fields.contains("username") || usernameFilled);
            if (i > 0 && step == LoginStep.CREDENTIALS && judged.progress().submitted().filter(s -> s == LoginStep.CREDENTIALS).isPresent()) {
                // 비밀번호를 넣은 뒤 같은 칸이 다시 보인다. 틀렸다는 근거 없이 두 번 넣지 않는다
                fillable = false;
            }
            if (!fillable) {
                break;
            }
            // 그 단계가 쓰는 칸만 푼다. 푸는 단계마다 접근 사건이 먼저 남는다(chat-service-connection 설계 「PR2 저장한 로그인 꺼내기 기록」)
            Optional<LoginCredentials> credentials = savedLogins.open(userId, site, origin, Set.copyOf(fields));
            if (credentials.isEmpty()) {
                break;
            }
            Map<String, byte[]> values = new HashMap<>();
            fields.forEach(field -> values.put(field, "username".equals(field) ? credentials.get().username() : credentials.get().password()));
            LoginValues filling = new LoginValues(values);
            try {
                judged = driver.fill(userId, loginTab, judged.progress(), filling);
            } finally {
                filling.wipe();
                credentials.get().wipe();
            }
            usernameFilled |= fields.contains("username");
            if (!judged.submitted()) {
                break;
            }
        }
        return judged;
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
            close(userId, result.tab());
        }
    }


    /** 로그인 탭을 칸을 비운 뒤 닫는다. 닫힌 것을 확인하지 못하면 카드 진행 기록처럼 잠금을 쥔 채 다음 점검에서 다시 닫는다. */
    private void close(Long userId, LoginTab loginTab) {
        logins.dispose(userId, loginTab);
    }


    /** 로그인 탭을 연 뒤의 기록이다. 기록하지 못해도 로그인 탭을 넘기거나 닫는 일은 이어 가도록 던지지 않는다. */
    private void record(Long userId, String site, SavedLoginEvent kind, SavedLoginReason reason) {
        try {
            savedLogins.record(userId, site, kind, reason);
        } catch (RuntimeException ex) {
            log.warn("relogin record failed site={} kind={}", site, ex.getClass().getSimpleName());
        }
    }
}
