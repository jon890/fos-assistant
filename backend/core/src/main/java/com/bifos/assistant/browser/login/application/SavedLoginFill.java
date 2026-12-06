package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserSiteBlocks;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.ProviderFill;
import com.bifos.assistant.browser.login.application.dto.SavedLoginTarget;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 저장한 아이디와 비밀번호를 Control Plane 이 연 로그인 탭에 넣고 결과를 기록한다(docs/features/browser/in-chat-login/design.md 의 「PR3 꺼내기 전
 * 확인」, 「PR6 다시 요청」). 다시 로그인({@link BrowserRelogin})과 카드의 다시 요청({@link LoginApprovals})이 함께 쓴다. 로그인 탭을 닫거나 카드에
 * 넘기는 일은 부르는 쪽이 한다. 값은 넣을 때마다 풀고 바로 지운다. 트랜잭션 밖에서 부른다.
 *
 * <p>처음 값을 풀기 직전에 작업 기록 한 줄을 남기고, 남기지 못하면 풀지 않는다({@link SavedLoginWorkLogs}).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SavedLoginFill {

    /** 한 시도 안에서 넣고 제출하는 단계의 상한이다. 아이디를 먼저 받는 사이트는 두 번 넣는다. */
    private static final int MAX_FILLS = 3;

    private final SavedLogins savedLogins;
    private final BrowserLoginDriver driver;
    private final BrowserSiteBlocks sites;
    private final SavedLoginWorkLogs workLogs;


    /**
     * 사람이 카드에서 다시 요청해 로그인 화면으로 돌아온 로그인 탭에 저장값을 넣는다(스펙 DECISION58). 설정과 key, 쓸 수 있는 줄, 저장한 로그인 호스트의
     * {@code https} 로그인 화면인지를 보고, 시도 상한은 세지 않는다. 쓸 수 있는 저장값이 없거나 넣지 않으면 빈 값이고 카드가 칸을 다시 보인다.
     */
    public Optional<Judged> card(Long userId, LoginTab tab, String site, LoginForm form, LoginStep step) {
        if (!savedLogins.available()) {
            return Optional.empty();
        }
        // 간편 로그인 방식만 있는 줄은 넣을 값이 없다
        Optional<SavedLoginTarget> target = savedLogins.target(userId, site).filter(found -> found.method() == null);
        if (target.isEmpty()) {
            return Optional.empty();
        }
        boolean blockedSite = sites.loginForUser(userId).test(form.url());
        if (blockedSite || !form.https() || !form.host().equals(target.get().loginHost())
            || (step != LoginStep.CREDENTIALS && step != LoginStep.USERNAME)) {
            record(userId, site, SavedLoginEvent.BLOCKED, blockedSite ? SavedLoginReason.SITE_BLOCKED : SavedLoginReason.NOT_LOGIN_PAGE);
            return Optional.empty();
        }
        Optional<Judged> last = forPerson(userId, tab, site);
        last.ifPresent(judged -> result(userId, site, judged));
        return last;
    }


    /**
     * 사람이 카드에서 고른 간편 로그인 단추로 넘어간 계정 로그인 탭에 계정 사이트 줄의 저장값을 넣는다(설계 「PR7 고른 단추와 새 탭, 팝업」, 스펙
     * DECISION58). 계정 로그인 호스트가 그 줄의 로그인 호스트이고 {@code https} 로그인 화면일 때만 넣는다. 넣지 않을 때는 그 실행의 로그인 화면이라
     * {@code BLOCKED} 를 기록하지 않고 막음 알림도 내지 않는다. {@code count} 면 시도를 계정 사이트 줄에 세고 그 줄의 상한(1시간 3번)을 본다. 사람이
     * 「다시 요청」 으로 다시 넣을 때는 세지 않는다. 넣지 않으면 빈 값이고 카드가 계정 로그인 칸을 보인다. 팝업이 닫히는 것까지 보아야 끝을 알므로 결과
     * 기록은 부르는 쪽이 끝을 본 뒤 {@link #result} 로 한다.
     */
    public Optional<ProviderFill> provider(
        Long userId, LoginTab account, String accountSite, LoginForm form, LoginStep step, boolean count, Long executionId) {
        if (!savedLogins.available()) {
            return Optional.empty();
        }
        Optional<SavedLoginTarget> target = savedLogins.target(userId, accountSite).filter(found -> found.method() == null);
        if (target.isEmpty() || sites.loginForUser(userId).test(form.url()) || !form.https() || !form.host().equals(target.get().loginHost())
            || !form.host().equals(account.loginHost()) || (step != LoginStep.CREDENTIALS && step != LoginStep.USERNAME)) {
            return Optional.empty();
        }
        if (count) {
            if (target.get().recentAttempts() >= BrowserRelogin.MAX_ATTEMPTS) {
                record(userId, accountSite, SavedLoginEvent.FAILED, SavedLoginReason.RATE_LIMITED);
                return Optional.empty();
            }
            savedLogins.markAttempt(userId, accountSite);
        }
        Long[] workLog = new Long[1];
        try {
            return Optional.of(new ProviderFill(fillLogged(userId, account, accountSite, executionId, workLog), workLog[0]));
        } catch (OpeningNotLogged ex) {
            return Optional.empty();
        } catch (RuntimeException ex) {
            if (workLog[0] != null) {
                workLogs.finished(workLog[0], WorkLogResult.UNKNOWN);
            }
            throw ex;
        }
    }


    /**
     * 간편 로그인이 계정 단계의 끝을 본 뒤 꺼내기 작업 기록의 결과를 채운다.
     *
     * @param last 끝을 본 판정. 끝을 보지 못하고 예외로 끝났으면 null 이고 결과 모름이다
     */
    public void finishProvider(ProviderFill filled, Judged last) {
        if (filled.workLogId() != null) {
            workLogs.finished(filled.workLogId(),
                last == null ? WorkLogResult.UNKNOWN : last.step() == LoginStep.DONE ? WorkLogResult.DONE : WorkLogResult.FAILED);
        }
    }


    /** 사람이 카드에서 한 꺼내기다. 실행이 없다. 작업 기록을 남기지 못하면 넣지 않고 카드가 칸을 다시 보인다. */
    private Optional<Judged> forPerson(Long userId, LoginTab tab, String site) {
        try {
            return Optional.of(fillAll(userId, tab, site, null));
        } catch (OpeningNotLogged ex) {
            return Optional.empty();
        }
    }


    /** 작업 기록을 남기지 못해 값을 풀지 않았다. */
    private static final class OpeningNotLogged extends IllegalStateException {

        OpeningNotLogged(RuntimeException cause) {
            super("saved login opening was not logged", cause);
        }
    }


    /**
     * 단계가 아이디나 아이디·비밀번호면 넣고 제출하기를 되풀이한다. 비밀번호만 받는 화면에는 같은 시도에서 아이디를 넣었을 때만 넣는다(설계 DECISION4).
     * 값은 넣을 때마다 풀고 바로 지운다. 처음 풀기 직전에 작업 기록을 남기고 끝에 결과를 채운다.
     *
     * @param executionId 다시 로그인을 부른 실행. 사람이 카드에서 한 꺼내기는 null 이다
     * @throws IllegalStateException 작업 기록을 남기지 못해 값을 풀지 않았을 때
     */
    Judged fillAll(Long userId, LoginTab loginTab, String site, Long executionId) {
        Long[] workLog = new Long[1];
        WorkLogResult outcome = WorkLogResult.UNKNOWN;
        try {
            Judged last = fillLogged(userId, loginTab, site, executionId, workLog);
            if (last.step() == LoginStep.DONE && !driver.resumeWork(userId, loginTab)) {
                // 작업 탭을 읽을 수 있을 때까지 같은 로그인 탭을 카드가 이어받는다.
                last = new Judged(LoginStep.SETTLED, last.form(), last.progress(), last.submitted());
            }
            outcome = last.step() == LoginStep.DONE ? WorkLogResult.DONE : WorkLogResult.FAILED;
            return last;
        } finally {
            if (workLog[0] != null) {
                workLogs.finished(workLog[0], outcome);
            }
        }
    }


    private Judged fillLogged(Long userId, LoginTab loginTab, String site, Long executionId, Long[] workLog) {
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
            if (workLog[0] == null) {
                try {
                    workLog[0] = workLogs.opening(userId, executionId, site);
                } catch (RuntimeException ex) {
                    log.warn("saved login opening was not logged site={} kind={}", site, ex.getClass().getSimpleName());
                    throw new OpeningNotLogged(ex);
                }
            }
            Optional<LoginCredentials> credentials = savedLogins.open(userId, site, Set.copyOf(fields));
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


    /** 넣은 결과를 기록하고 까닭을 돌려준다. 끝났으면 {@code USED} 이고 까닭은 null 이다. 틀린 비밀번호가 확실할 때만 {@code wrong_password} 다. */
    SavedLoginReason result(Long userId, String site, Judged last) {
        if (last.step() == LoginStep.DONE) {
            record(userId, site, SavedLoginEvent.USED, null);
            return null;
        }
        SavedLoginReason reason = last.step() != LoginStep.WRONG ? SavedLoginReason.NEEDS_HUMAN
            : last.form() != null && last.form().sureWrong(last.progress()) ? SavedLoginReason.WRONG_PASSWORD : SavedLoginReason.WRONG_UNSURE;
        record(userId, site, SavedLoginEvent.FAILED, reason);
        return reason;
    }


    /** 로그인 탭을 연 뒤의 기록이다. 기록하지 못해도 로그인 탭을 넘기거나 닫는 일은 이어 가도록 던지지 않는다. */
    void record(Long userId, String site, SavedLoginEvent kind, SavedLoginReason reason) {
        try {
            savedLogins.record(userId, site, kind, reason);
        } catch (RuntimeException ex) {
            log.warn("saved login record failed site={} kind={}", site, ex.getClass().getSimpleName());
        }
    }
}
