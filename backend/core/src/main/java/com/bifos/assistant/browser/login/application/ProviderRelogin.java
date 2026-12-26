package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.OfferedProvider;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.application.dto.ReloginTry;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.ReloginOrder;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import com.bifos.assistant.shared.error.FailureCause;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 저장한 간편 로그인 제공자 하나로 끊긴 로그인을 다시 한다(docs/features/browser/in-chat-login/design.md 의 「PR7 기억한 방식으로 다시 로그인」,
 * 「PR9 저장한 방식으로 바로 로그인」, 스펙 REQ21, REQ26).
 *
 * <p>{@link BrowserRelogin} 이 자리를 잡고 시도 상한과 경계를 보고 멈춘 탭을 판단한 뒤 방식 차례대로 부른다. Control Plane 이 새로 연 로그인 탭의 최상위가
 * 그 사이트(등록 도메인)이고 사용자가 그 사이트에서 고른 방식이 그대로일 때만 제공자 단추를 누른다. 카드의 간편 로그인과 같은 길({@link ProviderSteps#press})로
 * 계정 사이트의 저장값을 넣는다. 시도와 결과는 사이트 줄에 남기고, 계정 사이트 줄의 시도와 결과는 {@link ProviderSteps} 가 남긴다. 사이트 줄은
 * {@code RECHECK} 가 되지 않는다. 끝나면
 * 사이트 줄의 방식을 갱신한다. 결과에는 다음 방식으로 넘어갈지를 시도 하나로 단다. 단추 글과 주소는 로그에 넣지 않는다.
 * 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProviderRelogin {

    /** 다음 방식을 해 보는 계정 단계의 끝이다. */
    private static final Set<LoginStep> NEXT_STEPS = Set.of(LoginStep.WRONG, LoginStep.REJECTED);

    private final BrowserLoginDriver driver;
    private final ProviderSteps steps;
    private final BrowserLogins logins;
    private final SavedLoginFill fill;
    private final SavedLogins savedLogins;
    private final LoginSiteDisplays displays;


    /**
     * 멈춘 탭에서 그 제공자의 단추로 다시 로그인한다. 결과의 {@code tab} 이 있으면 부르는 쪽이 카드에 넘기거나 닫는다. 넘기면 계정 로그인 팝업도 함께 간다.
     *
     * @param entry 이 시도의 진행 기록. 멈춘 탭을 판단한 결과를 쥐고 로그인 탭은 아직 없다
     * @param tab 넘기기가 남긴 탭
     * @param chosen 멈춘 탭의 판단이 찾은 간편 로그인 단추
     * @param started 실제로 시도하기 직전에 부른다. 같은 실행의 시도를 기억하고 사이트 쪽 시도를 센다
     * @throws com.bifos.assistant.shared.error.ApiException 로그인 탭을 열 때 사람이 브라우저를 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     */
    Relogin attempt(LoginEntry entry, String tab, LoginMethod.Option chosen, Runnable started) {
        Long userId = entry.userId;
        String site = entry.site;
        started.run();
        Optional<LoginTab> opened = driver.open(entry.browserKey, tab);
        if (opened.isEmpty()) {
            fill.record(userId, site, SavedLoginEvent.FAILED, SavedLoginReason.TIMEOUT);
            return stopped(new Relogin(ReloginOutcome.FAILED, SavedLoginReason.TIMEOUT, false, site, LoginStep.UNKNOWN, null, null), chosen);
        }
        entry.tab = opened.get();
        ReloginOrder.Row siteRow = savedLogins.rows(userId, List.of(site)).get(LoginSites.key(site));
        if (siteRow == null || !siteRow.enabled() || !ReloginOrder.remembers(siteRow.method(), chosen)) {
            // 로그인 탭이 잠금을 잡기 전에 사용자가 사이트의 스위치나 방식을 바꿨을 수 있다
            logins.discard(entry);
            return Relogin.skipped(site);
        }
        if (!LoginSites.belongs(entry.tab.loginHost(), site)) {
            // 새 로그인 탭의 최상위가 그 사이트(등록 도메인) 밖이다. 제공자 단추를 누르지 않는다(스펙 REQ30)
            logins.discard(entry);
            fill.record(userId, site, SavedLoginEvent.BLOCKED, SavedLoginReason.NOT_LOGIN_PAGE);
            return stopped(Relogin.blocked(site, SavedLoginReason.NOT_LOGIN_PAGE, true), chosen);
        }
        entry.progress = driver.progress(entry.browserKey, entry.tab.loginHost(), Optional.empty(), 0, Set.of());
        List<LoginMethod.Option> options = LoginJudging.offered(entry, entry.shown).stream().map(OfferedProvider::option).toList();
        return pressed(entry, chosen, options);
    }


    /** 새 로그인 탭에서 같은 글의 단추를 누르고 결과대로 기록한다. 끝나지 않았으면 진행 기록을 카드에 넘기려고 맡긴다. */
    private Relogin pressed(LoginEntry entry, LoginMethod.Option chosen, List<LoginMethod.Option> options) {
        Long userId = entry.userId;
        Optional<Judged> pressed;
        try {
            pressed = steps.press(entry, chosen, options, true, false);
        } catch (RuntimeException ex) {
            log.warn("provider relogin press failed site={} cause={}", entry.site, FailureCause.trace(ex));
            logins.discard(entry);
            fill.record(userId, entry.site, SavedLoginEvent.FAILED, SavedLoginReason.TIMEOUT);
            return stopped(new Relogin(ReloginOutcome.FAILED, SavedLoginReason.TIMEOUT, false, entry.site, LoginStep.UNKNOWN, null, null), chosen);
        }
        if (pressed.isEmpty() && entry.taken.getAsBoolean()) {
            // 사람이 카드의 화면을 열어 누르지 않았다. 사이트의 로그인 실패가 아니라 기록하지 않고, 다음 방식도 해 보지 않는다
            logins.discard(entry);
            return stopped(new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, entry.site, LoginStep.UNKNOWN, null, null), chosen);
        }
        if (pressed.isEmpty()) {
            // 그 방식의 단추를 찾지 못했다. 다음 방식으로 간다
            logins.discard(entry);
            fill.record(userId, entry.site, SavedLoginEvent.FAILED, SavedLoginReason.METHOD_MISSING);
            return new Relogin(ReloginOutcome.FAILED, SavedLoginReason.METHOD_MISSING, false, entry.site, LoginStep.UNKNOWN, null, null)
                .tried(tried(chosen, null, ReloginTry.Result.NEXT));
        }
        Judged judged = pressed.get();
        LoginTab account = entry.provider == null ? null : entry.provider.account;
        String providerHost = account == null ? null : account.loginHost();
        entry.step = judged.step();
        entry.progress = judged.progress();
        if (judged.step() == LoginStep.DONE) {
            // 실제로 쓴 단추와 제공자 등록 도메인으로 사이트 줄의 방식을 갱신한다
            savedLogins.rememberProvider(userId, entry.site, entry.tab.loginHost(), entry.provider.method(entry.provider.typed() || entry.submits > 0));
            fill.reportKept(entry);
            // 판단이 끝을 봤다. 사람이 가져가지 않았으면 일반 다시 로그인처럼 기억한 작업 주소로 돌아간다
            if (!entry.taken.getAsBoolean() && !driver.resumeWork(entry.browserKey, entry.tab)) {
                log.info("provider relogin work page not resumed site={}", entry.site);
            }
            logins.discard(entry);
            fill.record(userId, entry.site, SavedLoginEvent.USED, null);
            log.info("provider relogin finished site={}", entry.site);
            return new Relogin(ReloginOutcome.DONE, null, false, entry.site, LoginStep.DONE, judged.progress(), null)
                .tried(tried(chosen, providerHost, ReloginTry.Result.DONE));
        }
        // 계정 사이트가 거부했으면 그 까닭을 남긴다. 글 없이 돌아옴은 사이트 줄의 값을 쓴 시도가 아니라 사이트 줄의 상태를 바꾸는 까닭으로 남기지 않는다
        if (judged.step() == LoginStep.REJECTED) {
            fill.record(userId, entry.site, SavedLoginEvent.FAILED, SavedLoginReason.SITE_REJECTED);
        } else if (!entry.stoppedByOpenedScreen(judged.step())) {
            fill.record(userId, entry.site, SavedLoginEvent.FAILED, SavedLoginReason.NEEDS_HUMAN);
        }
        logins.park(entry);
        // 틀림, 사이트 거부, 글 없이 돌아옴은 다음 방식을 해 본다(설계 「PR11 자동 로그인의 거부」)
        ReloginTry.Result kind = entry.provider.returned == null && (NEXT_STEPS.contains(judged.step()) || providerBlocked(entry))
            ? ReloginTry.Result.NEXT : ReloginTry.Result.STOP;
        log.info("provider relogin did not finish site={} step={} next={}", entry.site, judged.step(), kind == ReloginTry.Result.NEXT);
        return new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, entry.site, judged.step(), judged.progress(), entry.tab)
            .tried(tried(chosen, providerHost, kind));
    }


    /**
     * 제공자가 로그인을 막았다는 화면인가. 계정 로그인 탭에 저장값을 넣은 뒤 그 탭을 판단한 결과만 본다. 값을 넣지 않은 시도의 마지막 판단은 멈춘 탭의 옛
     * 판단이라 쓰지 않는다.
     */
    private static boolean providerBlocked(LoginEntry entry) {
        ProviderStage stage = entry.provider;
        LoginJudgment judgment = entry.shown == null ? null : entry.shown.judgment();
        return stage != null && stage.account != null && stage.account.tab().equals(entry.shownTab) && judgment != null && judgment.blocked();
    }


    private Relogin stopped(Relogin result, LoginMethod.Option chosen) {
        return result.tried(tried(chosen, null, ReloginTry.Result.STOP));
    }


    private ReloginTry tried(LoginMethod.Option chosen, String host, ReloginTry.Result result) {
        return new ReloginTry(chosen.site(), chosen.site() == null ? chosen.name() : displays.name(chosen.site(), host), result);
    }
}
