package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.JudgeSlot;
import com.bifos.assistant.browser.login.domain.JudgedWays;
import com.bifos.assistant.browser.login.domain.LoginJudgment;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.PressOutcome;
import com.bifos.assistant.browser.login.domain.type.WayKind;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 카드에서 고른 로그인 방법, "다른 방법", "새 코드 받기" 를 처리한다(docs/features/browser/in-chat-login/flow.md 의 「로그인 방법 고르기」). 고른 방법이 이미
 * 화면에 있으면 누르지 않고 카드만 바꾸고, 탭을 눌러야 나오면 Control Plane 이 연 로그인 탭에서 판단이 고른 요소를 누른다. 비서가 보던 멈춘 탭의 요소는 누르지
 * 않는다. 카드를 접지 않는다. 진행 기록의 잠금을 쥔 쪽이 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
class LoginWayChoices {

    /** 새 코드 받기 사이의 최소 간격이다. 두 번 누른 것으로 방금 받은 코드를 무효로 만들지 않는다. */
    static final Duration REFRESH_GAP = Duration.ofSeconds(3);

    private final BrowserLogins logins;
    private final BrowserLoginDriver driver;
    private final LoginScreens elements;
    private final LoginJudging judging;
    private final LoginCards cards;
    private final ProviderSteps steps;
    private final Clock clock;


    /** 방법, "다른 방법", "새 코드 받기" 의 번호면 처리한 카드다. 그 밖의 번호면 아무것도 하지 않고 빈 값이다. */
    Optional<LoginCardState> choose(LoginEntry entry, String stuckTab, String choiceId) {
        boolean back = LoginWayCards.BACK.equals(choiceId);
        boolean refresh = LoginWayCards.REFRESH.equals(choiceId);
        Optional<WayKind> kind = LoginWayCards.kind(choiceId);
        if (!back && !refresh && kind.isEmpty()) {
            return Optional.empty();
        }
        entry.recordHumanActivity(clock.instant());
        entry.unfilled = false;
        entry.unpressed = null;
        entry.refusedReason = null;
        entry.notDone = false;
        if (entry.card != null) {
            // 사람이 방법을 골랐다. 판단 전 기본 칸 카드로 돌아가지 않는다
            cards.takeUnjudged(entry.card, entry.browserKey);
        }
        int before = entry.presses;
        LoginCardState card = back ? back(entry, stuckTab) : refresh ? refresh(entry, stuckTab) : pick(entry, stuckTab, kind.orElseThrow());
        log.info("card login way site={} choice={} step={}", entry.site, back ? "back" : refresh ? "refresh" : kind.get().wire(), card.step());
        return Optional.of(logins.collapse(entry, before, null, card));
    }


    private LoginCardState pick(LoginEntry entry, String stuckTab, WayKind kind) {
        entry.ways.choose(kind);
        JudgeSlot.Result shown = entry.shown;
        if (entry.provider != null || entry.progress.submitted().isPresent()) {
            // 다른 방법으로 이미 시작했다. 첫 로그인 화면으로 돌아가 고른 방법을 찾는다
            return restart(entry) ? reveal(entry, stuckTab, kind, null) : logins.current(entry, stuckTab);
        }
        if (shown != null && shown.judgment() != null && LoginWayCards.visible(shown.judgment(), kind)) {
            return logins.current(entry, stuckTab);
        }
        return reveal(entry, stuckTab, kind, shown);
    }


    /**
     * 고른 방법이 나오게 로그인 탭의 요소를 누른다. 로그인 탭이 없으면 새로 연다. 새 탭의 화면이 앞서 판단한 화면과 내용이 같으면 그 판단의 번호를 그대로 써
     * 판단 한 번을 아끼고, 다르면 새로 판단한다.
     */
    private LoginCardState reveal(LoginEntry entry, String stuckTab, WayKind kind, JudgeSlot.Result shown) {
        if (entry.tab == null && !cards.openTab(entry, entry.browserKey, stuckTab)) {
            entry.step = LoginStep.UNKNOWN;
            entry.unpressed = LoginWayCards.name(entry, shown, option(shown, kind), kind);
            entry.ways.back();
            return new LoginCardState(entry.site, LoginSites.name(entry.site), LoginStep.UNKNOWN, List.of(), null, stuckTab).withUnpressed(entry.unpressed);
        }
        LoginTab tab = entry.tab;
        Optional<LoginScreenDigest> read = elements.digest(entry.browserKey, tab.tab()).map(entry::withDialog);
        boolean same = shown != null && shown.judgment() != null && read.filter(now -> now.contentPrint().equals(shown.digest().contentPrint())).isPresent();
        JudgeSlot.Result seen = same ? shown : read.flatMap(now -> judging.nowOn(entry, tab.tab())).orElse(null);
        LoginJudgment judgment = seen == null ? null : seen.judgment();
        if (judgment == null || !judgment.login() || LoginWayCards.visible(judgment, kind)) {
            return logins.current(entry, stuckTab);
        }
        LoginScreenDigest screen = same ? read.get() : seen.digest();
        JudgedWays.Option option = option(seen, kind);
        Optional<LoginScreenDigest.Element> opener = Optional.ofNullable(option).flatMap(found -> LoginWayCards.opener(found, screen));
        if (opener.isEmpty() || !press(entry, tab, screen, opener.get())) {
            entry.unpressed = LoginWayCards.name(entry, seen, option, kind);
            entry.ways.back();
        }
        return logins.current(entry, stuckTab);
    }


    private static JudgedWays.Option option(JudgeSlot.Result result, WayKind kind) {
        return result == null || result.judgment() == null ? null : result.judgment().ways().option(kind).orElse(null);
    }


    /** 그 요소를 누르고 화면이 자리 잡기를 기다린다. 눌리지 않았거나 눌렸는지 모르면 거짓이다. */
    private boolean press(LoginEntry entry, LoginTab tab, LoginScreenDigest screen, LoginScreenDigest.Element element) {
        logins.pressing(entry);
        PressOutcome outcome = screen.docOf(element).map(doc -> elements.attempt(entry.browserKey, tab, doc, element)).orElse(PressOutcome.NOT_SENT);
        if (outcome != PressOutcome.PRESSED) {
            log.info("card login way press skipped site={} outcome={}", entry.site, outcome);
            return false;
        }
        entry.progress = driver.settle(entry.browserKey, tab, entry.progress).progress();
        return true;
    }


    /** 새 코드를 받는다. 판단이 고른 단추가 있으면 누르고, 없으면 로그인 탭을 다시 열어 보이던 방법을 다시 찾는다. */
    private LoginCardState refresh(LoginEntry entry, String stuckTab) {
        Instant now = clock.instant();
        LoginEntry.WayStage stage = entry.ways;
        if (stage.refreshedAt != null && stage.refreshedAt.plus(REFRESH_GAP).isAfter(now)) {
            return logins.current(entry, stuckTab);
        }
        stage.refreshedAt = now;
        stage.renew();
        WayKind kind = stage.onPhone != null ? stage.onPhone : stage.chosen != null ? stage.chosen : WayKind.CODE;
        JudgeSlot.Result shown = entry.shown;
        entry.forgetApproval();
        if (entry.tab == null) {
            return reveal(entry, stuckTab, kind, shown);
        }
        Optional<LoginScreenDigest.Element> button = shown == null || shown.judgment() == null ? Optional.empty()
            : LoginWayCards.refresher(shown.judgment(), shown.digest());
        if (button.isPresent() && press(entry, entry.tab, shown.digest(), button.get())) {
            return logins.current(entry, stuckTab);
        }
        return restart(entry) ? reveal(entry, stuckTab, kind, null) : logins.current(entry, stuckTab);
    }


    /** 방법 목록으로 돌아간다. 지금 화면에 목록이 있으면 카드만 바꾸고, 다른 방법으로 넘어간 뒤면 로그인 탭을 처음 주소로 다시 연다. */
    private LoginCardState back(LoginEntry entry, String stuckTab) {
        boolean here = entry.provider == null && entry.progress.submitted().isEmpty() && LoginWayCards.asks(entry);
        entry.ways.back();
        entry.methodMissing = true;
        entry.forgetApproval();
        if (!here && entry.tab != null) {
            restart(entry);
        }
        return logins.current(entry, stuckTab);
    }


    /** 로그인 탭을 처음 주소로 다시 열고 앞 방법의 진행과 받은 값을 지운다. 열지 못하면 거짓이다. */
    private boolean restart(LoginEntry entry) {
        logins.pressing(entry);
        entry.forgetApproval();
        entry.forgetValues();
        if (entry.provider != null) {
            return steps.leave(entry);
        }
        if (!driver.reopen(entry.browserKey, entry.tab)) {
            log.info("card login way restart failed site={}", entry.site);
            return false;
        }
        entry.startedOver();
        entry.progress = driver.progress(entry.browserKey, entry.tab.loginHost(), Optional.empty(), 0, Set.of());
        // 입구로 들어온 카드면 처음 주소는 로그인 단추만 있는 화면이다. 방법이 있는 화면까지 다시 들어간다
        LoginEntrance.reenter(entry, judging, driver);
        return true;
    }
}
