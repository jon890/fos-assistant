package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCredentials;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.application.dto.ProviderFill;
import com.bifos.assistant.browser.login.application.dto.SavedLoginTarget;
import com.bifos.assistant.browser.loginattempt.application.WorkLogins;
import com.bifos.assistant.browser.loginattempt.application.dto.WorkLoginAttempt;
import com.bifos.assistant.browser.login.application.port.LoginKeepRecords;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.AutoPressResult;
import com.bifos.assistant.browser.login.domain.type.JudgeStage;
import com.bifos.assistant.browser.login.domain.type.JudgeStatus;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.shared.error.FailureCause;
import com.bifos.assistant.worklog.domain.type.WorkLogResult;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 저장한 아이디와 비밀번호를 Control Plane 이 연 로그인 탭에 넣고 결과를 기록한다(docs/features/browser/in-chat-login/design.md 의 「PR3 꺼내기 전
 * 확인」, 「PR6 다시 요청」, 「PR8 다시 로그인과 기억한 방식」). 다시 로그인({@link BrowserRelogin})과 카드의 다시 요청({@link LoginApprovals}),
 * 간편 로그인의 계정 로그인 탭이 함께 쓴다. 넣을 칸과 끝은 판단 호출이 정하고, 넣기 직전의 경계는 {@link LoginFill} 이 본다. 로그인 탭을 닫거나 카드에
 * 넘기는 일은 부르는 쪽이 한다. 비밀번호는 넣을 때마다 풀고 바로 지운다. 트랜잭션 밖에서 부른다.
 *
 * <p>처음 값을 풀기 직전에 작업 기록 한 줄을 남기고, 남기지 못하면 풀지 않는다({@link SavedLoginWorkLogs}).
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SavedLoginFill {

    /** 한 시도 안에서 넣고 제출하는 단계의 상한이다. 아이디를 먼저 받는 사이트는 두 번 넣는다. */
    private static final int MAX_FILLS = 3;
    /** 한 화면에서 자동으로 이어 가는 시도의 상한이다. 질문이 이어지는 화면에서 멈추지 않게 한다. */
    private static final int MAX_AUTO = 2;

    private final SavedLogins savedLogins;
    private final LoginValueSaving saving;
    private final BrowserLoginDriver driver;
    private final SavedLoginWorkLogs workLogs;
    private final LoginScreens elements;
    private final LoginJudging judging;
    private final LoginFill loginFill;
    private final LoginKeepRecords keepRecords;
    private final WorkLogins works;


    /**
     * 사람이 카드에서 다시 요청해 로그인 화면으로 돌아온 로그인 탭에 저장값을 넣는다(스펙 DECISION58). 설정과 key, 쓸 수 있는 줄, 그 줄의 등록 도메인 아래
     * {@code https} 로그인 화면인지를 본다(설계 「PR9 값을 넣는 범위」). 칸은 판단이 고른다. 쓸 수 있는 저장값이 없거나 넣지 않으면 빈 값이고 카드가 칸을 다시
     * 보인다.
     */
    public Optional<Judged> card(LoginEntry entry, LoginForm form, LoginStep step) {
        return card(entry, form, step, false);
    }


    /**
     * {@link #card(LoginEntry, LoginForm, LoginStep)} 와 같다. {@code humanRetry} 면 사이트 거부 카드에서 사람이 누른 "다시 해 보기" 라 다시 확인인 줄도
     * 연다(설계 「PR11 다시 해 보기」).
     */
    public Optional<Judged> card(LoginEntry entry, LoginForm form, LoginStep step, boolean humanRetry) {
        Long userId = entry.userId;
        String site = entry.site;
        int submitted = entry.submits;
        if (!savedLogins.available()) {
            return Optional.empty();
        }
        // 간편 로그인 방식만 있는 줄은 넣을 값이 없다. 방식을 기억한 줄도 자기 값이 남아 있으면 넣는다
        Optional<SavedLoginTarget> target = (humanRetry ? savedLogins.target(userId, site, true) : savedLogins.target(userId, site))
            .filter(SavedLoginTarget::hasValues);
        if (target.isEmpty()) {
            return Optional.empty();
        }
        boolean blockedSite = BrowserTabControl.nonPublicAddress(form.url());
        if (blockedSite || !form.https() || !LoginSites.belongs(form.host(), site) || (step != LoginStep.CREDENTIALS && step != LoginStep.USERNAME)) {
            record(userId, site, SavedLoginEvent.BLOCKED, SavedLoginReason.NOT_LOGIN_PAGE);
            return Optional.empty();
        }
        Optional<Judged> last = forPerson(entry, humanRetry);
        if (entry.fillWithheld) {
            // 저장하지 않는 사이트라 넣다가 멈췄다. 실패로 적지 않고, 넣은 것이 없으면 카드가 칸을 다시 보인다
            return entry.submits == submitted ? Optional.empty() : last;
        }
        last.ifPresent(judged -> {
            SavedLoginReason reason = result(userId, site, judged);
            confirmed(entry, site, reason, judged);
        });
        return last;
    }


    /**
     * 사람이 카드에서 고른 간편 로그인 단추로 넘어간 계정 로그인 탭({@link LoginEntry#working()})에 계정 사이트 줄의 저장값을 넣는다(설계 「PR7 고른 단추와
     * 새 탭, 팝업」, 스펙 DECISION58). 계정 로그인 탭 화면이 그 줄의 등록 도메인 아래 {@code https} 로그인 화면일 때만 넣는다. 넣지 않을 때는 그 실행의
     * 로그인 화면이라 {@code BLOCKED} 를 기록하지 않고 막음 알림도 내지 않는다. {@code count} 면 이 일이 그 계정 사이트에 자동으로 로그인할
     * 기회를 쓴다({@link WorkLogins}). 사람이 「다시 요청」 으로 다시 넣을 때는 쓰지 않는다. 넣지 않으면 빈 값이고 카드가 계정 로그인 칸을 보인다. 팝업이 닫히는 것까지 보아야
     * 끝을 알므로 결과 기록은 부르는 쪽이 끝을 본 뒤 {@link #result} 로 한다.
     */
    public Optional<ProviderFill> provider(LoginEntry entry, LoginForm form, LoginStep step, boolean count) {
        Long userId = entry.userId;
        String accountSite = entry.workingSite();
        if (!savedLogins.available()) {
            return Optional.empty();
        }
        Optional<SavedLoginTarget> target = savedLogins.target(userId, accountSite).filter(SavedLoginTarget::hasValues);
        if (target.isEmpty() || BrowserTabControl.nonPublicAddress(form.url()) || !form.https() || !LoginSites.belongs(form.host(), accountSite)
            || (step != LoginStep.CREDENTIALS && step != LoginStep.USERNAME)) {
            return Optional.empty();
        }
        WorkLoginAttempt attempt = null;
        if (count) {
            Optional<WorkLoginAttempt> begun = works.begin(entry.browserKey, accountSite);
            if (begun.isEmpty()) {
                return Optional.empty();
            }
            attempt = begun.get();
        }
        int submitted = entry.submits;
        Long[] workLog = new Long[1];
        try {
            Judged last = fillLogged(entry, accountSite, entry.originExecutionId, workLog, false);
            if (entry.fillWithheld && entry.submits == submitted) {
                // 저장하지 않는 사이트라 넣지 않았다. 기회를 쓰지 않은 것으로 되돌린다
                undo(attempt);
                return Optional.empty();
            }
            return Optional.of(new ProviderFill(last, workLog[0], attempt));
        } catch (OpeningNotLogged ex) {
            undo(attempt);
            return Optional.empty();
        } catch (RuntimeException ex) {
            if (workLog[0] != null) {
                workLogs.finished(workLog[0], WorkLogResult.UNKNOWN);
            }
            finish(attempt, false);
            throw ex;
        }
    }


    /**
     * 간편 로그인이 계정 단계의 끝을 본 뒤 꺼내기 작업 기록의 결과를 채운다.
     *
     * @param last 끝을 본 판정. 끝을 보지 못하고 예외로 끝났으면 null 이고 결과 모름이다
     */
    public void finishProvider(ProviderFill filled, Judged last) {
        finish(filled.attempt(), last != null && last.step() == LoginStep.DONE);
        if (filled.workLogId() != null) {
            workLogs.finished(filled.workLogId(),
                last == null ? WorkLogResult.UNKNOWN : last.step() == LoginStep.DONE ? WorkLogResult.DONE : WorkLogResult.FAILED);
        }
    }


    private void finish(WorkLoginAttempt attempt, boolean done) {
        if (attempt != null) {
            works.finish(attempt, done);
        }
    }


    private void undo(WorkLoginAttempt attempt) {
        if (attempt != null) {
            works.undo(attempt);
        }
    }


    /** 간편 로그인의 다시 로그인이 끝났을 때 켠 사이트를 적는다. */
    void reportKept(LoginEntry entry) {
        entry.reportKept(keepRecords);
    }


    /** 사람이 카드에서 한 꺼내기다. 실행이 없다. 작업 기록을 남기지 못하면 넣지 않고 카드가 칸을 다시 보인다. */
    private Optional<Judged> forPerson(LoginEntry entry, boolean humanRetry) {
        try {
            return Optional.of(fillAll(entry, null, humanRetry));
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
     * 판단이 아이디나 비밀번호 칸을 고른 로그인 화면이면 그 칸 값만 풀어 넣고 제출하기를 되풀이한 뒤, 마지막 화면의 단계를 판단으로 정한다(설계 「PR8
     * 다시 로그인과 기억한 방식」). 비밀번호만 받는 화면에는 같은 시도에서 아이디를 넣었을 때만 넣는다(설계 DECISION4). 넣은 아이디는 흐름이 끝날 때까지
     * {@link LoginEntry#savedUsername} 에 두어 판단 요약에서 가리고, 비밀번호는 넣은 뒤 바로 지운다. 처음 풀기 직전에 작업 기록을 남기고 끝에 결과를 채운다.
     *
     * @param executionId 다시 로그인을 부른 실행. 사람이 카드에서 한 꺼내기는 null 이다
     * @return 마지막 판정. 단계는 판단으로 정한 카드 단계이고, 값을 넣기 전부터 로그인 화면이 아니었으면 {@code NOT_LOGIN} 이다
     * @throws IllegalStateException 작업 기록을 남기지 못해 값을 풀지 않았을 때
     */
    Judged fillAll(LoginEntry entry, Long executionId) {
        return fillAll(entry, executionId, false);
    }


    private Judged fillAll(LoginEntry entry, Long executionId, boolean humanRetry) {
        Long[] workLog = new Long[1];
        WorkLogResult outcome = WorkLogResult.UNKNOWN;
        try {
            Judged last = fillLogged(entry, entry.site, executionId, workLog, humanRetry);
            // 끝은 판단이 정했다. 기억한 작업 주소로 돌아가고 다시 판정하지 않는다. 돌아간 화면에 로그인이 다시 보이면 비서가 고리를 처음부터 다시 연다.
            if (last.step() == LoginStep.DONE && !driver.resumeWork(entry.browserKey, entry.tab)) {
                log.info("saved login could not return to the work page site={}", entry.site);
            }
            outcome = last.step() == LoginStep.DONE ? WorkLogResult.DONE : WorkLogResult.FAILED;
            if (last.step() == LoginStep.DONE) {
                entry.reportKept(keepRecords);
            }
            return last;
        } finally {
            if (workLog[0] != null) {
                workLogs.finished(workLog[0], outcome);
            }
        }
    }


    private Judged fillLogged(LoginEntry entry, String site, Long executionId, Long[] workLog, boolean humanRetry) {
        entry.fillWithheld = false;
        LoginTab tab = entry.working();
        Judged judged = new Judged(LoginStep.UNKNOWN, null, entry.progress);
        Optional<JudgeSlot.Result> shown = openSiteFields(entry, tab, first(entry, tab));
        boolean usernameFilled = false;
        boolean passwordFilled = false;
        for (int i = 0; i < MAX_FILLS; i++) {
            // 틀렸다는 글이 남은 로그인 화면은 처음 넣을 때만 넣는다. 우리가 넣은 뒤의 틀림은 다시 넣지 않는다
            boolean first = !usernameFilled && !passwordFilled;
            // 보안문자가 함께 있는 화면은 그 글자 없이 내면 실패가 쌓이므로 넣지 않고 사람에게 넘긴다(스펙 REQ5)
            List<String> fields = shown.map(JudgeSlot.Result::judgment).filter(found -> found.login() && found.captcha() == null
                && (found.stage() == JudgeStage.CREDENTIALS || (first && found.stage() == JudgeStage.WRONG))).map(SavedLoginFill::fields).orElse(List.of());
            boolean fillable = !fields.isEmpty() && (fields.contains("username") || usernameFilled) && !(passwordFilled && fields.contains("password"));
            if (!fillable) {
                break;
            }
            if (!saving.allowed(entry, site)) {
                // 저장한 값이 있어도 저장하지 않는 사이트에는 넣지 않는다. 값을 풀지 않고 지우지도 않는다
                log.info("saved login not filled site={}", site);
                entry.fillWithheld = true;
                break;
            }
            entry.countAttempt();
            openLog(entry.userId, site, executionId, workLog);
            Optional<LoginCredentials> credentials = humanRetry ? savedLogins.open(entry.userId, site, Set.copyOf(fields), true)
                : savedLogins.open(entry.userId, site, Set.copyOf(fields));
            if (credentials.isEmpty()) {
                break;
            }
            Map<String, byte[]> values = new HashMap<>();
            fields.forEach(field -> values.put(field, "username".equals(field) ? credentials.get().username() : credentials.get().password()));
            LoginValues filling = new LoginValues(values);
            try {
                if (fields.contains("username")) {
                    // 다음 화면이 넣은 아이디를 그려도 판단에 가지 않게 흐름이 끝날 때까지 가리기용으로 쥔다(스펙 REQ7)
                    entry.savedUsername = LoginEntry.replace(entry.savedUsername, credentials.get().username());
                }
                entry.filling();
                judged = loginFill.fill(entry, filling).orElseGet(() -> new Judged(LoginStep.UNKNOWN, null, entry.progress));
                entry.shown = null;
            } finally {
                filling.wipe();
                credentials.get().wipe();
            }
            entry.progress = judged.progress();
            if (!judged.submitted()) {
                break;
            }
            entry.submits++;
            entry.credentialsSite = site;
            entry.lastFilled = Set.copyOf(fields);
            entry.savedFilled |= site.equals(entry.site);
            usernameFilled |= fields.contains("username");
            passwordFilled |= fields.contains("password");
            if (fields.contains("password")) {
                // 이 흐름이 그 사이트 줄의 비밀번호를 넣고 제출했다. 카드가 이어받아 추가 인증 뒤 끝나도 그 줄의 값이 확인된 것이다
                entry.savedValuesSite = site;
            }
            if (entry.provider != null && judged.step() == LoginStep.LEFT) {
                // 간편 로그인의 계정 탭이 계정 호스트를 떠났다. 계정 단계의 끝은 ProviderSteps 가 본다
                return judged;
            }
            shown = afterSubmit(entry, tab, judgeNow(entry, tab.tab()));
        }
        return new Judged(stepOf(entry, shown, entry.submits > 0), judged.form(), entry.progress, judged.submitted());
    }


    /**
     * 제출 뒤 화면에서 사람 없이 이어 간다. 판단이 스스로 누를 단추(유지 질문의 유지 단추 등)를 골랐으면 누르고 화면이 자리 잡기를 기다려 다시 판단한다. 승인
     * 화면이면 카드로 넘기기 전에 기기 기억을 켠다(login-keep 설계 「길마다 켜는 자리」).
     */
    private Optional<JudgeSlot.Result> afterSubmit(LoginEntry entry, LoginTab tab, Optional<JudgeSlot.Result> shown) {
        Optional<JudgeSlot.Result> now = shown;
        for (int i = 0; i < MAX_AUTO && now.isPresent() && judging.autoPress(entry, tab, now.get()) != AutoPressResult.NONE; i++) {
            driver.settle(entry.browserKey, tab.tab());
            now = judgeNow(entry, tab.tab());
        }
        if (stage(now) == JudgeStage.APPROVAL) {
            judging.keep(entry, tab.tab(), now.get());
        }
        return now;
    }


    /** 멈춘 탭에서도 단추를 고르지 못했으면 저장값을 열지 않고 현재 화면을 다시 묻는다. */
    Optional<JudgeSlot.Result> retrySiteLogin(LoginEntry entry, String tab, Map<String, Object> blocked) {
        return elements.digest(entry.browserKey, tab).flatMap(read -> judging.again(entry, read, blocked, List.of()));
    }


    /** 새 탭에 자체 로그인 칸이 없으면 단추를 고르고, 칸이 나올 때까지 이어서 누른다. 실패하면 최신 화면과 막힌 이유로 한 번만 다시 판단한다. */
    private Optional<JudgeSlot.Result> openSiteFields(LoginEntry entry, LoginTab tab, Optional<JudgeSlot.Result> shown) {
        int presses = 0;
        for (int attempt = 0; attempt < MAX_AUTO && shown.isPresent(); attempt++) {
            LoginJudgment judgment = shown.get().judgment();
            if (!needsSiteButton(entry, judgment) || entry.screenHeld) {
                break;
            }
            boolean chosen = opensSiteLogin(entry, judgment);
            if (chosen && judging.autoPress(entry, tab, shown.get()) == AutoPressResult.PRESSED) {
                driver.settle(entry.browserKey, tab.tab());
                shown = judgeNow(entry, tab.tab());
                presses++;
                boolean more = shown.map(JudgeSlot.Result::judgment).filter(next -> opensSiteLogin(entry, next)).isPresent();
                if (more && presses < LoginEntrance.MAX_PRESSES && LoginSites.belongs(shown.get().digest().host(), entry.site)) {
                    // 안내 창을 닫았거나 메뉴를 열었다. 로그인 칸이 나올 때까지 이어서 누르고, 누르지 못한 횟수는 세지 않는다
                    attempt--;
                    continue;
                }
                entered(entry, shown);
                return shown;
            }
            Map<String, Object> blocked = chosen ? Map.of("reason", "site_login_press_failed", "picked", judgment.flow().auto())
                : Map.of("reason", "site_login_not_chosen");
            log.info("site login fields unavailable site={} reason={} attempt={}", entry.site, blocked.get("reason"), attempt + 1);
            if (attempt + 1 == MAX_AUTO) {
                break;
            }
            Optional<JudgeSlot.Result> retried = retrySiteLogin(entry, tab.tab(), blocked);
            if (retried.isEmpty()) {
                break;
            }
            shown = retried;
            entry.shown = retried.get();
            entry.shownTab = tab.tab();
        }
        return shown;
    }


    /** 눌러 들어간 로그인 화면이 같은 사이트의 다른 호스트에 있으면 그 호스트에서 값을 넣고, 처음 주소를 다시 열면 다시 들어가게 적는다. */
    private void entered(LoginEntry entry, Optional<JudgeSlot.Result> shown) {
        String host = shown.map(result -> result.digest().host()).orElse(entry.tab.loginHost());
        entry.entered = true;
        if (!host.equals(entry.tab.loginHost()) && LoginSites.belongs(host, entry.site)) {
            entry.tab = entry.tab.withLoginHost(host);
            entry.progress = driver.progress(entry.browserKey, host, Optional.empty(), 0, Set.of());
        }
    }


    static boolean needsSiteButton(LoginEntry entry, LoginJudgment judgment) {
        return entry.savedSiteLogin && entry.provider == null && judgment != null && judgment.login() && judgment.stage() == JudgeStage.CREDENTIALS
            && judgment.username() == null && judgment.password() == null && judgment.captcha() == null && judgment.consent() == null;
    }


    /** 모델이 자체 로그인 칸으로 가는 단추를 골랐다. 단추 번호는 새 탭에서 다시 판단하고 누르기 경계를 거친다. */
    static boolean opensSiteLogin(LoginEntry entry, LoginJudgment judgment) {
        return needsSiteButton(entry, judgment) && judgment.flow() != null
            && judgment.flow().auto() != null && !LoginJudging.providerButton(judgment, judgment.flow().auto());
    }


    private static JudgeStage stage(Optional<JudgeSlot.Result> result) {
        return result.map(JudgeSlot.Result::judgment).filter(LoginJudgment::login).map(LoginJudgment::stage).orElse(null);
    }


    /**
     * 넣기 전 로그인 탭 화면의 판단이다. 멈춘 탭에서 본 판단은 새 로그인 탭이 같은 주소이고 판단이 고른 아이디, 비밀번호 칸이 같은 서명으로 있을 때만 옮겨
     * 쓴다(설계 DECISION37). 이미 로그인돼 서비스 화면이 열렸거나 화면이 바뀌었으면 새 탭을 다시 판단한다.
     */
    private Optional<JudgeSlot.Result> first(LoginEntry entry, LoginTab tab) {
        Optional<LoginScreenDigest> digest = elements.digest(entry.browserKey, tab.tab());
        if (digest.isEmpty()) {
            return Optional.empty();
        }
        JudgeSlot.Result carried = entry.shown;
        if (carried != null && !opensSiteLogin(entry, carried.judgment()) && tab == entry.tab && tab.stuckTab() != null
            && tab.stuckTab().equals(entry.shownTab) && sameFields(carried, digest.get())) {
            return Optional.of(carried);
        }
        return judgeOn(entry, tab.tab(), digest.get());
    }


    /**
     * 옮겨 온 판단의 아이디, 비밀번호 칸이 지금 화면에 같은 서명으로 있는가. 주소가 다르거나 판단이 없으면 아니다. 끼워진 화면의 칸은 탭마다 화면 번호가 달라
     * 옮기지 않고 새 탭을 다시 판단한다.
     */
    private static boolean sameFields(JudgeSlot.Result carried, LoginScreenDigest digest) {
        LoginJudgment judgment = carried.judgment();
        if (judgment == null || !carried.digest().url().equals(digest.url())) {
            return false;
        }
        return Stream.of(judgment.username(), judgment.password()).filter(Objects::nonNull)
            .allMatch(n -> carried.digest().element(n).filter(element -> element.frame() != 0).isEmpty()
                && Optional.ofNullable(carried.digest().signatures().get(n)).flatMap(digest::bySignature).isPresent());
    }


    /** 그 탭의 화면 요약을 판단한다. 카드가 이어받으면 그 판단을 보이도록 진행 기록에 둔다. 요약을 읽지 못하거나 판단이 없으면 빈 값이다. */
    Optional<JudgeSlot.Result> judgeNow(LoginEntry entry, String tab) {
        return elements.digest(entry.browserKey, tab).flatMap(digest -> judgeOn(entry, tab, digest));
    }


    private Optional<JudgeSlot.Result> judgeOn(LoginEntry entry, String tab, LoginScreenDigest digest) {
        Optional<JudgeSlot.Result> judged = judging.now(entry, digest);
        judged.ifPresent(result -> {
            entry.shown = result;
            entry.shownTab = tab;
        });
        return judged;
    }


    /** 판단이 고른 아이디와 비밀번호 칸이다. 넣는 차례로 둔다. */
    private static List<String> fields(LoginJudgment judgment) {
        List<String> fields = new ArrayList<>();
        if (judgment.username() != null) {
            fields.add("username");
        }
        if (judgment.password() != null) {
            fields.add("password");
        }
        return fields;
    }


    /**
     * 마지막 화면의 판단을 카드 단계로 바꾼다(docs/features/browser/in-chat-login/flow.md 의 「로그인 고리」). 끝인지는 판단의 상태만 정하고 다시 확인하지
     * 않는다. 판단 실패는 {@code UNKNOWN}, 사람이 할 일은 {@code HUMAN} 이다. 제출 전부터 로그인 화면이 아니었으면 {@code NOT_LOGIN} 이다. 누르지 못한
     * 유지 질문은 로그인 뒤 화면이라 끝이다(login-keep 설계 DECISION13). 간편 로그인으로 원래 사이트에 돌아온 화면의 판단({@link ProviderSteps})도 이것으로
     * 바꾼다.
     */
    static LoginStep stepOf(LoginEntry entry, Optional<JudgeSlot.Result> shown, boolean submitted) {
        Optional<LoginJudgment> judgment = shown.map(JudgeSlot.Result::judgment);
        if (judgment.isEmpty()) {
            return LoginStep.UNKNOWN;
        }
        JudgeStatus status = LoginJudgment.statusOf(judgment.get(), submitted);
        if (status == JudgeStatus.MOVING) {
            // 넘어가는 중이라 아직 정하지 못했다. 고리가 다시 본다
            return LoginStep.UNKNOWN;
        }
        if (status == JudgeStatus.DONE) {
            return LoginStep.DONE;
        }
        if (status == JudgeStatus.NOT_LOGIN) {
            return LoginStep.NOT_LOGIN;
        }
        return switch (judgment.get().stage()) {
            case CREDENTIALS -> LoginStep.CREDENTIALS;
            case WRONG -> LoginStep.WRONG;
            case APPROVAL, HUMAN -> LoginStep.HUMAN;
            case CODE -> LoginStep.CODE;
            case QUESTION -> LoginStep.QUESTION;
            case CAPTCHA -> LoginStep.CAPTCHA;
            case CONSENT -> LoginStep.CONSENT;
            case ACCOUNT -> LoginStep.ACCOUNT;
            // 제출 전부터 보인 거부 화면은 이 값의 거부가 아니다(설계 「PR11 사이트 거부의 판단」)
            case REJECTED -> submitted ? LoginStep.REJECTED : LoginStep.UNKNOWN;
            default -> LoginStep.UNKNOWN;
        };
    }


    /** 처음 값을 풀기 직전에 작업 기록 한 줄을 남긴다. 남기지 못하면 풀지 않는다. */
    private void openLog(Long userId, String site, Long executionId, Long[] workLog) {
        if (workLog[0] != null) {
            return;
        }
        try {
            workLog[0] = workLogs.opening(userId, executionId, site);
        } catch (RuntimeException ex) {
            log.warn("saved login opening was not logged site={} cause={}", site, FailureCause.trace(ex));
            throw new OpeningNotLogged(ex);
        }
    }


    /** 넣은 결과를 기록하고 까닭을 돌려준다. 끝났으면 {@code USED} 이고 까닭은 null 이다. 제출한 뒤 판단이 틀렸다고 보면 {@code wrong_password} 다. */
    SavedLoginReason result(Long userId, String site, Judged last) {
        if (last.step() == LoginStep.DONE) {
            try {
                // 저장값을 넣고 제출해 끝났으니 그 값의 로그인이 확인됐다
                savedLogins.recordValuesUsed(userId, site);
            } catch (RuntimeException ex) {
                log.warn("saved login record failed site={} cause={}", site, FailureCause.trace(ex));
            }
            return null;
        }
        // 저장값을 제출한 뒤 판단이 틀렸다는 글을 찾은 것이라 확실한 틀림이다(설계 「PR8 단계와 카드」). 모델이 잘못 보면 사람이 한 번 다시 넣는 손해다.
        // 넣기 전부터 화면에 있던 오류 글은 이 저장값의 틀림이 아니라 저장값을 다시 확인으로 바꾸지 않는다
        SavedLoginReason reason = switch (last.step()) {
            case WRONG -> last.submitted() ? SavedLoginReason.WRONG_PASSWORD : SavedLoginReason.NEEDS_HUMAN;
            // 사이트 거부는 다음 방식으로 넘긴다(설계 「PR11 자동 로그인의 거부」). 제출한 뒤의 화면에서만 나온다
            case REJECTED -> SavedLoginReason.SITE_REJECTED;
            default -> SavedLoginReason.NEEDS_HUMAN;
        };
        record(userId, site, SavedLoginEvent.FAILED, reason);
        return reason;
    }


    /**
     * 끝을 이미 {@link #result} 가 확인된 값으로 기록했으면 카드가 끝날 때 다시 기록하지 않게 표시를 지운다.
     *
     * @param site 저장값을 넣은 줄. 그 뒤 계정 로그인 탭이 옮겨 간 사이트가 아니다
     */
    static void confirmed(LoginEntry entry, String site, SavedLoginReason reason, Judged last) {
        if (reason == null && last.step() == LoginStep.DONE) {
            entry.savedValuesSite = null;
            if (entry.provider != null && entry.provider.isAccount(site)) {
                entry.provider.row(site).savedUsed = false;
            }
        }
    }


    /** 로그인 탭을 연 뒤의 기록이다. 기록하지 못해도 로그인 탭을 넘기거나 닫는 일은 이어 가도록 던지지 않는다. */
    void record(Long userId, String site, SavedLoginEvent kind, SavedLoginReason reason) {
        try {
            savedLogins.record(userId, site, kind, reason);
        } catch (RuntimeException ex) {
            log.warn("saved login record failed site={} cause={}", site, FailureCause.trace(ex));
        }
    }
}
