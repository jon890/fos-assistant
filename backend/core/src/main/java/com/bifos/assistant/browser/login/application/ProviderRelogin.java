package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.OfferedProvider;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.application.dto.SavedLoginTarget;
import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 기억한 간편 로그인 방식으로 끊긴 로그인을 다시 한다(docs/features/browser/in-chat-login/design.md 의 「PR7 기억한 방식으로 다시 로그인」, 스펙
 * REQ21).
 *
 * <p>{@link BrowserRelogin} 이 자리를 잡고 시도 상한과 경계를 보고 멈춘 탭을 판단한 뒤 부른다. 판단이 고른 간편 로그인 단추 가운데 기억한 방식과 같은
 * 제공자의 단추가 있을 때만, Control Plane 이 새로 연 로그인 탭에서 그 단추를 누르고 카드의 간편 로그인과 같은 길({@link ProviderSteps#press})로 계정 사이트의
 * 저장값을 넣는다. 시도와 결과는 사이트 줄에 남기고, 계정 사이트 줄의 시도와 결과는 {@link ProviderSteps} 가 남긴다. 사이트 줄은 {@code RECHECK} 가
 * 되지 않는다. 단추 글과 주소는 로그에 넣지 않는다. 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ProviderRelogin {

    private final BrowserLoginDriver driver;
    private final ProviderSteps steps;
    private final BrowserLogins logins;
    private final SavedLoginFill fill;
    private final SavedLogins savedLogins;


    /**
     * 멈춘 탭에서 기억한 방식으로 다시 로그인한다. 결과의 {@code tab} 이 있으면 부르는 쪽이 카드에 넘기거나 닫는다. 넘기면 계정 로그인 팝업도 함께 간다.
     *
     * @param entry 다시 로그인의 진행 기록. 멈춘 탭을 판단한 결과를 쥐고 로그인 탭은 아직 없다
     * @param tab 넘기기가 남긴 탭
     * @param target 방식이 있는 사이트 줄
     * @param judged 멈춘 탭이 로그인 화면이라고 본 판단
     * @param started 실제로 시도하기 직전에 부른다. 같은 실행의 시도를 기억한다
     */
    Relogin attempt(LoginEntry entry, String tab, SavedLoginTarget target, JudgeSlot.Result judged, Runnable started) {
        Long userId = entry.userId;
        String site = entry.site;
        LoginMethod known = target.method();
        List<OfferedProvider> offered = LoginJudging.offered(entry, judged);
        Optional<LoginMethod.Option> chosen = offered.stream().filter(each -> same(known, each)).findFirst().map(OfferedProvider::option);
        if (chosen.isEmpty()) {
            return missing(userId, site, LoginStep.CREDENTIALS);
        }
        started.run();
        savedLogins.markAttempt(userId, site);
        Optional<LoginTab> opened = driver.open(userId, tab);
        if (opened.isEmpty()) {
            fill.record(userId, site, SavedLoginEvent.FAILED, SavedLoginReason.TIMEOUT);
            return new Relogin(ReloginOutcome.FAILED, SavedLoginReason.TIMEOUT, false, site, LoginStep.UNKNOWN, null, null);
        }
        entry.tab = opened.get();
        if (savedLogins.target(userId, site).map(SavedLoginTarget::method).filter(target.method()::equals).isEmpty()) {
            // 로그인 탭이 잠금을 잡기 전에 사용자가 기억한 방식을 지웠거나 바꿨다
            logins.discard(entry);
            return Relogin.skipped(site);
        }
        if (!entry.tab.loginHost().equals(target.loginHost())) {
            // 새 로그인 탭이 방식을 기록할 때의 로그인 호스트 밖으로 옮겨 갔다. 단추를 누르지 않는다
            logins.discard(entry);
            fill.record(userId, site, SavedLoginEvent.BLOCKED, SavedLoginReason.NOT_LOGIN_PAGE);
            return Relogin.blocked(site, SavedLoginReason.NOT_LOGIN_PAGE, true);
        }
        entry.progress = driver.progress(userId, entry.tab.loginHost(), Optional.empty(), 0, Set.of());
        return pressed(entry, chosen.get(), offered.stream().map(OfferedProvider::option).toList(), known.providerSite() == null);
    }


    /**
     * 판단의 단추가 기억한 방식과 같은 제공자인가. 둘 다 제공자 등록 도메인이 있으면 그것으로 본다. 등록 도메인 없이 기억한 옛 방식은 글이 같거나, 판단이
     * 정한 등록 도메인의 이름표가 기억한 이름과 같은 단추다(설계 DECISION41).
     */
    private static boolean same(LoginMethod known, OfferedProvider offered) {
        if (known.sameProvider(offered.site(), offered.choice().label())) {
            return true;
        }
        return known.providerSite() == null && offered.site() != null && LoginSites.name(offered.site()).equals(known.name());
    }


    /** 새 로그인 탭에서 같은 글의 단추를 누르고 결과대로 기록한다. 끝나지 않았으면 진행 기록을 카드에 넘기려고 맡긴다. */
    private Relogin pressed(LoginEntry entry, LoginMethod.Option chosen, List<LoginMethod.Option> options, boolean fillSite) {
        Long userId = entry.userId;
        Optional<Judged> pressed;
        try {
            pressed = steps.press(entry, chosen, options, true);
        } catch (RuntimeException ex) {
            log.warn("provider relogin press failed site={} kind={}", entry.site, ex.getClass().getSimpleName());
            logins.discard(entry);
            fill.record(userId, entry.site, SavedLoginEvent.FAILED, SavedLoginReason.TIMEOUT);
            return new Relogin(ReloginOutcome.FAILED, SavedLoginReason.TIMEOUT, false, entry.site, LoginStep.UNKNOWN, null, null);
        }
        if (pressed.isEmpty()) {
            logins.discard(entry);
            return missing(userId, entry.site, LoginStep.UNKNOWN);
        }
        Judged judged = pressed.get();
        entry.step = judged.step();
        entry.progress = judged.progress();
        if (judged.step() == LoginStep.DONE) {
            if (fillSite && chosen.site() != null) {
                // 옛 방식에 판단이 찾은 제공자 등록 도메인을 채운다
                savedLogins.rememberProvider(userId, entry.site, entry.tab.loginHost(), entry.provider.method());
            }
            logins.discard(entry);
            fill.record(userId, entry.site, SavedLoginEvent.USED, null);
            log.info("provider relogin finished site={}", entry.site);
            return new Relogin(ReloginOutcome.DONE, null, false, entry.site, LoginStep.DONE, judged.progress(), null);
        }
        fill.record(userId, entry.site, SavedLoginEvent.FAILED, SavedLoginReason.NEEDS_HUMAN);
        logins.park(entry);
        log.info("provider relogin needs a person site={} step={}", entry.site, judged.step());
        return new Relogin(ReloginOutcome.FAILED, SavedLoginReason.NEEDS_HUMAN, false, entry.site, judged.step(), judged.progress(), entry.tab);
    }


    /** 같은 글의 단추가 없다. 누르지 않고 기록한 뒤 카드로 간다. 카드는 기억한 방식으로 한 번 눌러 보고 같은 글의 단추가 없으면 선택지를 다시 보인다. */
    private Relogin missing(Long userId, String site, LoginStep step) {
        fill.record(userId, site, SavedLoginEvent.FAILED, SavedLoginReason.METHOD_MISSING);
        return new Relogin(ReloginOutcome.FAILED, SavedLoginReason.METHOD_MISSING, false, site, step, null, null);
    }
}
