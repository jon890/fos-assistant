package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.lock.application.BrowserOwnership;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.Relogin;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.AutoPressResult;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.ReloginOutcome;
import com.bifos.assistant.browser.login.domain.type.TabReopen;
import com.bifos.assistant.shared.error.FailureCause;
import java.time.Clock;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import java.util.function.Supplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 로그인 칸 없이 로그인 입구만 있는 화면에서 로그인 화면까지 들어간다(docs/features/browser/in-chat-login/flow.md 의 "로그인 입구 누르기"). 카드를 띄우기 전에
 * 로그인 탭을 열고, 판단이 고른 입구나 가린 안내 창의 닫기 단추를 {@link LoginJudging#autoPress} 의 경계로 누른 뒤 다음 화면을 다시 판단한다. 값은 넣지 않는다.
 * 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginEntrance {

    /** 한 번에 누르는 상한이다. 안내 창 닫기, 메뉴 열기, 로그인 누르기에 한 번의 여유를 둔다. */
    static final int MAX_PRESSES = 4;

    private final BrowserOwnership owners;
    private final BrowserLoginDriver driver;
    private final BrowserLogins logins;
    private final LoginJudging judging;
    private final SavedLoginFill fill;
    private final Clock clock;


    /**
     * 그 탭의 화면을 로그인 탭으로 열어 로그인 화면까지 들어간다.
     *
     * @return 로그인 화면이 나왔거나 판단을 받지 못했으면 카드가 이어받을 로그인 탭이 있는 결과다. 새로 연 화면이 이미 로그인돼 있으면
     * {@link ReloginOutcome#NO_LOGIN_SCREEN}, 들어가지 못했으면 {@link ReloginOutcome#NOT_OPENED} 이고 로그인 탭은 닫았다
     * @throws com.bifos.assistant.shared.error.ApiException 로그인 탭을 열 때 사람이 브라우저를 쥐고 있으면 {@code BROWSER_HUMAN_HELD}
     */
    public Relogin enter(BrowserKey browserKey, String tab, String site, Long originExecutionId) {
        long opens = owners.screenOpens(browserKey.userId());
        Optional<LoginTab> opened = driver.open(browserKey, tab);
        if (opened.isEmpty()) {
            return notOpened(site, "tab");
        }
        LoginEntry entry = new LoginEntry(browserKey, clock.instant());
        entry.taken = () -> owners.screenOpens(browserKey.userId()) != opens;
        entry.site = site;
        entry.judgeOrigin = originExecutionId;
        entry.originExecutionId = originExecutionId;
        entry.child = true;
        entry.loginRequested = true;
        entry.tab = opened.get();
        entry.progress = driver.progress(browserKey, entry.tab.loginHost(), Optional.empty(), 0, Set.of());
        try {
            // 지나온 화면에 간편 로그인 단추가 있었는가. 들어가지 못하면 그 방법을 카드로 보인다
            AtomicBoolean offered = new AtomicBoolean();
            Optional<JudgeSlot.Result> shown = walk(entry, judging, driver, () -> {
                Optional<JudgeSlot.Result> judged = fill.judgeNow(entry, entry.tab.tab());
                judged.filter(result -> offers(result, site)).ifPresent(result -> offered.set(true));
                return judged;
            }, result -> false);
            return finish(entry, shown, offered.get());
        } catch (RuntimeException ex) {
            log.warn("login entrance failed site={} cause={}", site, FailureCause.trace(ex));
            logins.discard(entry);
            return notOpened(site, "failed");
        }
    }


    /**
     * 입구를 눌러 들어온 카드의 로그인 탭을 처음 주소로 다시 열었으면 로그인 화면까지 다시 들어간다. 처음 주소는 입구만 있는 화면이라, 들어가지 않으면 다시 넣을 칸이
     * 없어 받은 값을 버린다. 들어가지 못해 간편 로그인을 보인 카드면 광고 같은 앞 화면을 지나 그 단추가 보이는 화면까지만 간다. 입구로 들어오지 않은 카드면 아무것도
     * 하지 않는다. 진행 기록의 잠금을 쥔 쪽이 부른다.
     */
    static void reenter(LoginEntry entry, LoginJudging judging, BrowserLoginDriver driver) {
        if (entry.entered) {
            walk(entry, judging, driver, () -> judging.nowOn(entry, entry.tab.tab()), result -> false);
        } else if (entry.entranceLeft) {
            // 앞 화면의 닫기 단추와 로그인 링크도 입구라, 다시 들어가는 동안만 누를 수 있게 한다
            entry.entranceLeft = false;
            try {
                walk(entry, judging, driver, () -> judging.nowOn(entry, entry.tab.tab()), result -> offers(result, entry.site));
            } finally {
                entry.entranceLeft = true;
            }
        }
    }


    /**
     * 입구가 아닌 화면이 나올 때까지 누르고 다시 판단한다. 카드의 사이트를 벗어난 화면에서는 누르지 않는다. 마지막으로 본 화면의 판단을 돌려준다.
     *
     * @param enough 입구가 남아 있어도 더 누르지 않고 멈출 화면인가
     */
    private static Optional<JudgeSlot.Result> walk(LoginEntry entry, LoginJudging judging, BrowserLoginDriver driver,
        Supplier<Optional<JudgeSlot.Result>> judge, Predicate<JudgeSlot.Result> enough) {
        Optional<JudgeSlot.Result> shown = judge.get();
        for (int i = 0; i < MAX_PRESSES && more(shown) && shown.filter(enough).isEmpty() && LoginSites.belongs(shown.get().digest().host(), entry.site); i++) {
            if (!moving(shown) && judging.autoPress(entry, entry.tab, shown.get()) == AutoPressResult.NONE) {
                return shown;
            }
            driver.settle(entry.browserKey, entry.tab.tab());
            shown = judge.get();
        }
        return shown;
    }


    private static boolean more(Optional<JudgeSlot.Result> shown) {
        return moving(shown) || shown.map(JudgeSlot.Result::judgment).filter(LoginJudgment::entrance).isPresent();
    }


    private static boolean moving(Optional<JudgeSlot.Result> shown) {
        return shown.map(JudgeSlot.Result::judgment).filter(judgment -> judgment.flow().moving()).isPresent();
    }


    private Relogin finish(LoginEntry entry, Optional<JudgeSlot.Result> shown, boolean offered) {
        String site = entry.site;
        LoginJudgment judgment = shown.map(JudgeSlot.Result::judgment).orElse(null);
        if (judgment != null && !judgment.login() && judgment.flow().done()) {
            logins.discard(entry);
            return new Relogin(ReloginOutcome.NO_LOGIN_SCREEN, null, false, site, LoginStep.NOT_LOGIN, null, null);
        }
        if (judgment != null && (!judgment.login() || judgment.entrance())) {
            return left(entry, shown, judgment.login() ? "entrance_left" : "not_login", offered);
        }
        String host = shown.map(result -> result.digest().host()).orElse(entry.tab.loginHost());
        if (!LoginSites.belongs(host, site)) {
            // 입구가 다른 등록 도메인으로 갔다. 카드의 사이트와 다른 곳에 값을 받지 않는다. 비서가 그 화면을 열어 다시 알린다
            return left(entry, shown, "other_site", offered);
        }
        entry.entered = true;
        return parked(entry, shown, host);
    }


    /**
     * 입구로 들어가지 못했다. 지나온 화면에 간편 로그인 단추가 있었으면 그 방법을 카드로 보인다. 비서는 그 단추를 누를 수 없어, 카드도 없으면 로그인할 길이 없다.
     * 지금 화면에 그 단추가 남아 있으면 그대로 맡기고, 떠났으면 처음 화면을 다시 열어 단추가 보이던 화면까지 다시 들어간다. 사람이 화면을 열었거나 그 화면으로
     * 돌아가지 못했으면 로그인 탭을 닫는다.
     */
    private Relogin left(LoginEntry entry, Optional<JudgeSlot.Result> shown, String reason, boolean offered) {
        if (offered && !entry.taken.getAsBoolean()) {
            Optional<JudgeSlot.Result> back = shown.filter(result -> offers(result, entry.site));
            if (back.isEmpty() && driver.reopen(entry.browserKey, entry.tab) == TabReopen.OPENED) {
                back = walk(entry, judging, driver, () -> fill.judgeNow(entry, entry.tab.tab()), result -> offers(result, entry.site))
                    .filter(result -> offers(result, entry.site));
            }
            if (back.isPresent()) {
                entry.entranceLeft = true;
                log.info("login entrance fell back to providers site={} reason={}", entry.site, reason);
                return parked(entry, back, back.get().digest().host());
            }
        }
        logins.discard(entry);
        return notOpened(entry.site, reason);
    }


    /** 카드의 사이트 화면이고, 카드에 보일 간편 로그인 단추가 있는 로그인 화면인가. */
    private static boolean offers(JudgeSlot.Result shown, String site) {
        LoginJudgment judgment = shown.judgment();
        return judgment != null && judgment.login() && !judgment.providers().isEmpty() && LoginSites.belongs(shown.digest().host(), site);
    }


    /** 그 화면을 카드가 이어받게 맡긴다. */
    private Relogin parked(LoginEntry entry, Optional<JudgeSlot.Result> shown, String host) {
        String site = entry.site;
        entry.tab = entry.tab.withLoginHost(host);
        entry.progress = driver.progress(entry.browserKey, host, Optional.empty(), 0, Set.of());
        entry.step = SavedLoginFill.stepOf(entry, shown, false);
        logins.park(entry);
        log.info("login entrance entered site={} step={} presses={}", site, entry.step, entry.presses);
        Relogin result = new Relogin(ReloginOutcome.FAILED, null, false, site, entry.step, entry.progress, entry.tab);
        return entry.siteBlocked.get() ? result.withSiteBlocked() : result;
    }


    private static Relogin notOpened(String site, String reason) {
        log.info("login entrance not entered site={} reason={}", site, reason);
        return new Relogin(ReloginOutcome.NOT_OPENED, null, false, site, LoginStep.NOT_LOGIN, null, null);
    }
}
