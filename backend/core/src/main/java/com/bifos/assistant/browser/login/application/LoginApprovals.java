package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCardMarks;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.type.ButtonUse;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.browser.login.domain.type.PressOutcome;
import com.bifos.assistant.browser.login.domain.type.TabReopen;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 휴대폰 앱 승인을 기다리는 로그인 카드의 단추 누르기와 다시 요청이다(docs/features/browser/in-chat-login/design.md 의 「PR6 카드 단추와 누르기」,
 * 「PR6 다시 요청」, 설계 DECISION24, DECISION25).
 *
 * <p>사람이 카드에서 누른 단추만, 카드가 보인 같은 문서에서 누른다. 다시 보내는 단추도 사람이 「다시 요청」 을 누를 때만 누른다. 다시 요청이 저장값을
 * 넣어도 시도 상한에 세지 않는다(스펙 DECISION58). 진행 기록은 {@link BrowserLogins} 가 갖고 여기서는 그 잠금을 잡고 쓴다. 부르는 쪽이 주인과
 * 넘기기를 확인한 뒤 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginApprovals {

    /**
     * 카드 단추를 누를 수 있는 단계다. 승인 기다림, 2단계 인증, 그림 글자(로그인 칸과 함께인 그림 글자 포함), 정보 제공 동의, 계정 고르기다. 누르는 단추는
     * 카드에 올린 번호뿐이다.
     */
    private static final Set<LoginStep> PRESSABLE_STEPS = Set.of(LoginStep.HUMAN, LoginStep.CODE, LoginStep.CAPTCHA, LoginStep.CREDENTIALS,
        LoginStep.WRONG, LoginStep.CONSENT, LoginStep.ACCOUNT);
    /** 같은 진행 기록의 다시 요청 사이의 최소 간격이다. 두 번 누른 것으로 승인 요청이 두 번 가지 않게 한다. */
    static final Duration RETRY_GAP = Duration.ofSeconds(10);

    private final BrowserLogins logins;
    private final LoginScreens elements;
    private final LoginJudging judging;
    private final BrowserLoginDriver driver;
    private final SavedLoginFill fill;
    private final ProviderSteps steps;
    private final LoginCards cards;
    private final AccountPicks picks;
    private final Clock clock;


    /**
     * 카드 단추를 누른다. 진행 기록이 없거나, 끝났거나, 승인 기다림, 2단계 인증, 그림 글자 단계가 아니거나, 카드에 보인 번호가 아니면 누르지 않고 지금 상태를 돌려준다.
     *
     * @throws ApiException 잠금을 3초 안에 잡지 못하면 {@code BROWSER_LOGIN_BUSY}, 카드가 닫혔으면 {@code CONVERSATION_NOT_FOUND}, 사람이 쥐고
     * 있으면 {@code BROWSER_HUMAN_HELD}
     */
    public LoginCardState action(BrowserKey browserKey, UUID key, String stuckTab, String actionId) {
        Optional<LoginEntry> found = logins.entry(browserKey, key);
        if (found.isEmpty()) {
            return logins.view(browserKey, key, stuckTab);
        }
        LoginEntry entry = waitLocked(found.get());
        try {
            if (!entry.finished && entry.reenter) {
                // 저장할 값을 다시 받는 동안은 단추를 누르거나 화면을 다시 판단하지 않는다. 판단이 끝을 보면 값을 받기 전에 로그인을 마쳐 저장하지 못한다
                entry.refusedReason = null;
                return LoginCards.reenter(entry);
            }
            LoginEntry.Pick pick = entry.actions.get(actionId);
            // 카드에 올린 단추(승인 화면, 2단계 인증 요청, 그림 글자의 "다른 그림", 동의 허용, 계정 항목)만 누른다
            if (entry.finished || entry.tab == null || !PRESSABLE_STEPS.contains(entry.step) || pick == null) {
                return LoginCards.state(entry, null);
            }
            entry.refusedReason = null;
            int before = entry.presses;
            return logins.collapse(entry, before, pressedKind(entry.step), pressAndSettle(entry, pick));
        } finally {
            entry.lock.unlock();
        }
    }


    /**
     * 시간이 지난 승인을 다시 요청한다. 카드에 보인 판단이 다시 보내는 단추를 골랐으면 그것을 누르고, 없으면 로그인 화면으로 다시 가서 처음부터 한다(저장한 값이
     * 있으면 그 값으로, 없으면 카드가 칸을 다시 보인다). 같은 진행 기록에서 10초 안에 다시 오면 아무것도 하지 않고 지금 상태를 돌려준다.
     *
     * @throws ApiException {@link #action} 과 같다
     */
    public LoginCardState retry(BrowserKey browserKey, UUID key, String stuckTab) {
        Optional<LoginEntry> found = logins.entry(browserKey, key);
        if (found.isEmpty()) {
            return logins.view(browserKey, key, stuckTab);
        }
        LoginEntry entry = waitLocked(found.get());
        try {
            if (!entry.finished && entry.reenter) {
                // 저장할 값을 다시 받는 동안은 로그인을 처음부터 다시 하지 않는다
                entry.refusedReason = null;
                return LoginCards.reenter(entry);
            }
            Instant now = clock.instant();
            if (!entry.finished && entry.tab != null && entry.step == LoginStep.REJECTED
                && (entry.retriedAt == null || !entry.retriedAt.plus(RETRY_GAP).isAfter(now))) {
                entry.retriedAt = now;
                entry.refusedReason = null;
                entry.recordHumanActivity(now);
                entry.keepForRetry();
                int before = entry.presses;
                if (entry.provider != null) {
                    // 간편 로그인의 계정 탭에서 만난 거부다. 원래 사이트 화면에 계정 사이트의 값을 넣지 않도록 고른 단추부터 다시 한다
                    return logins.collapse(entry, before, null, restartProvider(entry));
                }
                return logins.collapse(entry, before, LoginCardMarks.CREDENTIALS, again(entry));
            }
            // 승인 화면을 본 기록만 다시 요청한다. 로그인을 마치고 같은 주소에 머무는 화면은 처음부터 다시 하지 않는다
            if (entry.finished || entry.tab == null || entry.step != LoginStep.HUMAN || !entry.approvalSeen
                || (entry.retriedAt != null && entry.retriedAt.plus(RETRY_GAP).isAfter(now))) {
                // 사이트가 응답하지 않은 카드를 바로 다시 눌렀다. 안내를 거부 문구로 바꾸지 않는다
                return !entry.finished && entry.unanswered ? LoginCards.unanswered(entry) : LoginCards.state(entry, null);
            }
            entry.retriedAt = now;
            entry.refusedReason = null;
            entry.recordHumanActivity(now);
            Optional<LoginEntry.Pick> resend = entry.resend();
            // 승인 기다림의 다시 요청은 사람이 다시 승인을 기다리는 단계로 돌아가므로 접지 않는다
            int before = entry.presses;
            if (resend.isPresent()) {
                return logins.collapse(entry, before, null, pressAndSettle(entry, resend.get()));
            }
            entry.keepForRetry();
            return logins.collapse(entry, before, null, restart(entry));
        } finally {
            entry.lock.unlock();
        }
    }


    /**
     * 사이트 거부 카드의 "다시 해 보기" 다(설계 「PR11 다시 해 보기」). 로그인 탭을 처음 주소로 다시 열고 진행 기록이 쥔 값을 넣어 제출한다. 쥔 값이 없으면
     * 그 사이트 줄의 저장값(확인 안 됨 포함)을 세지 않고 넣는다. 넣을 값이 없으면 거부 문구를 둔 채 칸을 보인다.
     */
    private LoginCardState again(LoginEntry entry) {
        Long userId = entry.userId;
        String message = entry.message;
        logins.pressing(entry);
        entry.forgetApproval();
        entry.forgetSecondPassword();
        LoginForm.Progress fresh = driver.progress(entry.browserKey, entry.tab.loginHost(), Optional.empty(), 0, Set.of());
        TabReopen reopened = driver.reopen(entry.browserKey, entry.tab);
        if (reopened == TabReopen.NO_RESPONSE) {
            return unanswered(entry);
        }
        if (reopened == TabReopen.FAILED) {
            return LoginCards.state(entry, null);
        }
        entry.startedOver();
        entry.progress = fresh;
        LoginEntrance.reenter(entry, judging, driver);
        // 입구를 누르면 앞 화면의 안내를 지운다. 다시 넣을 값이 없을 때 보일 거부 문구는 들어간 뒤에 적는다
        entry.retryMessage = message;
        // 사람이 낸 값은 아직 저장하지 않고 진행 기록이 쥐고 있다. 그 값을 다시 넣고, 시간이 지나 지웠으면 저장값을 넣는다
        Optional<LoginCardState> refilled = cards.refillRejected(logins, judging, entry);
        if (refilled.isPresent()) {
            log.info("card retry site={} step={}", entry.site, entry.step);
            return refilled.get();
        }
        Judged judged = driver.judge(entry.browserKey, entry.tab, fresh);
        if (judged.form() != null && (judged.step() == LoginStep.CREDENTIALS || judged.step() == LoginStep.USERNAME)) {
            Optional<Judged> filled = fill.card(entry, judged.form(), judged.step(), true);
            if (filled.isPresent()) {
                // 저장값으로 새로 넣었다. 카드에 앞서 넣은 값은 이번 로그인에 쓰지 않아 저장 후보에서 지운다. 남기면 로그인이 끝날 때 방금 쓴 저장값을 덮는다
                entry.forgetValues();
                judged = filled.get();
            }
        }
        log.info("card retry site={} step={}", entry.site, judged.step());
        return apply(entry, judged);
    }


    /**
     * 로그인 화면을 다시 열지 못했다. 값을 넣지 않고 사이트가 응답하지 않는다는 카드로 두어 사이트가 살아난 뒤 다시 누르게 한다. 닫지 않은 확인 창이 이동을 막은
     * 것이면 사람이 원격 화면에서 답을 고르게 한다.
     */
    private static LoginCardState unanswered(LoginEntry entry) {
        if (entry.dialogOpen) {
            return LoginCards.state(entry, null);
        }
        entry.unanswered = true;
        log.info("card retry unanswered site={}", entry.site);
        return LoginCards.unanswered(entry);
    }


    /** 로그인 화면으로 돌아가 처음부터 한다. 로그인 칸이 이미 보이면 그 화면을 쓰고, 아니면 로그인 탭을 처음 주소로 다시 연다. */
    private LoginCardState restart(LoginEntry entry) {
        Long userId = entry.userId;
        if (entry.provider != null) {
            return restartProvider(entry);
        }
        LoginForm.Progress fresh = driver.progress(entry.browserKey, entry.tab.loginHost(), Optional.empty(), 0, Set.of());
        Judged judged = driver.judge(entry.browserKey, entry.tab, fresh);
        if ((judged.form() == null || judged.form().cardFields(judged.step()).isEmpty())
            && driver.reopen(entry.browserKey, entry.tab) != TabReopen.OPENED) {
            return LoginCards.state(entry, null);
        }
        entry.startedOver();
        entry.progress = fresh;
        entry.forgetApproval();
        entry.forgetSecondPassword();
        LoginEntrance.reenter(entry, judging, driver);
        Optional<LoginCardState> refilled = cards.refillRejected(logins, judging, entry);
        if (refilled.isPresent()) {
            log.info("card approval restarted site={} step={}", entry.site, entry.step);
            return refilled.get();
        }
        judged = driver.judge(entry.browserKey, entry.tab, fresh);
        if (judged.form() != null && (judged.step() == LoginStep.CREDENTIALS || judged.step() == LoginStep.USERNAME)) {
            Optional<Judged> filled = fill.card(entry, judged.form(), judged.step());
            if (filled.isPresent()) {
                // 저장값으로 새로 넣었다. 카드에 앞서 넣은 값은 이번 로그인에 쓰지 않아 저장 후보에서 지운다. 넣은 저장 아이디는 가리기용으로 남는다
                entry.forgetValues();
                judged = filled.get();
            }
        }
        log.info("card approval restarted site={} step={}", entry.site, judged.step());
        return apply(entry, judged);
    }


    /**
     * 간편 로그인으로 들어간 승인 기다림을 처음부터 다시 한다. 팝업을 닫고 로그인 탭을 처음 주소로 다시 연 뒤 같은 글의 단추를 다시 누른다. 같은 글의 단추가
     * 없으면 누르지 않고 간편 로그인 선택지를 다시 보인다.
     */
    private LoginCardState restartProvider(LoginEntry entry) {
        boolean rejected = entry.step == LoginStep.REJECTED;
        // 다시 연 화면에 단추가 없어 누르지 않고 끝나도 앞 요청의 응답 없음 안내가 남지 않게 한다
        entry.unanswered = false;
        entry.forgetApproval();
        entry.forgetSecondPassword();
        entry.forgetValues();
        Optional<Judged> again = steps.again(entry);
        log.info("card provider login restarted site={} pressed={}", entry.site, again.isPresent());
        if (again.isPresent()) {
            return logins.appliedProvider(entry, again.get());
        }
        if (rejected && entry.provider != null && entry.provider.unanswered) {
            String loginTab = entry.tab.tab();
            if (!loginTab.equals(entry.working().tab()) || !loginTab.equals(entry.judgedTab().tab())) {
                // 계정 팝업은 이미 닫았다. 카드와 원격 화면이 닫힌 팝업이 아니라 로그인 탭을 보게 한다. 로그인 탭에서 이어진 계정 화면은 그대로 남아 있어 두고 본다
                if (entry.provider.account != null) {
                    entry.provider.account.release().close();
                }
                entry.provider = entry.provider.atLoginTab();
                entry.refreshWatch.run();
            }
            return unanswered(entry);
        }
        Judged judged = driver.judge(entry.browserKey, entry.working(), entry.progress);
        entry.step = judged.step();
        // 다시 연 화면에 같은 글의 단추가 없다. 기억한 방식이 있어도 선택지를 다시 보인다
        entry.methodMissing = entry.provider == null;
        LoginCardState state = LoginCards.state(entry, judged.form());
        LoginCardState offered = entry.provider != null || judged.form() == null ? state
            : cards.offer(entry.browserKey, entry.site, state, judged.form(), false, LoginJudging.providers(entry, entry.shown), true);
        // 앞서 본 판단은 승인 화면의 것이다. 다시 연 로그인 화면을 바로 판단해 그 화면의 단추로 선택지를 고른다
        LoginCardState refreshed = judging.card(entry, entry.working().tab(), judged.form(), offered, true);
        if (entry.unpressed != null) {
            // 사람이 고른 방식의 다시 누르기에 실패하면 응답과 잠금 사이의 읽기에도 같은 이름과 까닭, 새 화면의 칸을 보인다
            entry.viewed = BrowserLogins.unpressed(entry, refreshed);
            return entry.viewed;
        }
        return refreshed;
    }


    /** 사람이 고른 단추를 누르고 단계가 바뀔 때까지 기다린다. 누르기 직전 확인이 어긋나면 누르지 않고 다시 읽은 상태를 돌려준다. */
    private LoginCardState pressAndSettle(LoginEntry entry, LoginEntry.Pick pick) {
        // 카드가 보인 단추는 판단할 탭(간편 로그인이면 마지막으로 고른 탭이나 돌아온 탭)의 것이다
        LoginTab tab = entry.judgedTab();
        // 누르기가 보인 판단을 잊기 전에 누른 화면의 문서를 적어 둔다
        Double origin = entry.shown == null ? null : entry.shown.digest().timeOrigin();
        boolean leaves = entry.step == LoginStep.ACCOUNT || entry.step == LoginStep.CONSENT;
        entry.humanPressed = null;
        logins.pressing(entry);
        PressOutcome outcome = elements.attempt(entry.browserKey, tab, pick.doc(), pick.element());
        if (outcome != PressOutcome.NOT_SENT && (pick.use() == ButtonUse.CODE_LOGIN || pick.use() == ButtonUse.OTHER_METHOD)) {
            // 이제부터는 앞서 낸 비밀번호가 아니라 인증번호나 다른 방법으로 하는 로그인이다. 눌렸는지 모를 때도 앞서 낸 값을 이 로그인을 끝낸 값으로 보지 않는다
            entry.choseOtherWay();
        }
        if (outcome != PressOutcome.NOT_SENT && entry.step == LoginStep.CODE) {
            // 사람이 고른 인증번호 요청이다. 눌렸는지 모를 때도 요청한 것으로 적어, 다음 아이디나 비밀번호 제출까지 서버가 바뀐 화면의 요청 단추를 스스로 누르지
            // 않는다(스펙 DECISION54). 문자가 두 번 가지 않게 한다
            entry.requestedAt = entry.submits;
            entry.requestedLabel = pick.element().label();
        }
        if (outcome != PressOutcome.PRESSED) {
            log.info("card approval press skipped site={} reason={}", entry.site, outcome == PressOutcome.UNKNOWN ? "press_unknown" : "press_not_sent");
            // 화면이 바뀌어 누르지 않았다. 숨은 요소가 끼어 번호만 밀리면 지문이 같아 옛 번호의 판단이 다시 나오므로, 그 판단을 지우고 1초를 기다리지 않고 지금 화면을 바로 판단한다
            forgetShown(entry);
            // 휴대폰 승인으로 로그인 탭이 사이트로 넘어간 뒤 남은 단추를 누른 경우다. 판단이 끝을 보면 끝이다
            return logins.judgedEnd(entry, judging.card(entry, tab.tab(), LoginCards.state(entry, null), true));
        }
        log.info("card approval pressed site={}", entry.site);
        entry.recordHumanActivity(clock.instant());
        if (leaves && origin != null) {
            // 계정 항목과 동의 단추는 누르면 화면이 넘어간다. 넘어가기 전의 같은 화면을 다시 판단한 카드를 열지 않게 누른 자리를 적는다
            entry.humanPressed = new LoginEntry.Pressed(tab.tab(), origin, pick.element().n(), pick.element().label(), System.nanoTime());
        }
        if (!pick.account().isEmpty() && entry.provider != null && entry.provider.returned == null) {
            // 사람이 고른 계정 항목이다. 로그인이 끝나면 방식과 함께 이 계정을 기억한다(설계 「PR9 동의와 계정 고르기」)
            picks.chosen(entry, pick.account());
        }
        // 다시 보내기처럼 같은 문서의 남은 시간만 바뀌면 지문이 같아 앞 판단의 시계를 쓰게 된다. 누른 화면의 판단을 지워 바뀐 화면을 다시 판단한다
        forgetShown(entry);
        // 사람이 고른 단추로 바뀐 화면이다. 로그인 칸이 보여도 시간 지남이 아니라 그 화면의 단계다. 다시 승인 화면이면 다시 본 것으로 둔다
        entry.approvalSeen = false;
        Judged settled = driver.settle(entry.browserKey, tab, entry.progress);
        return apply(entry, pick.account().isEmpty() ? steps.afterFill(entry, settled) : steps.afterAccount(entry, settled));
    }


    /**
     * 카드 단추의 누른 종류다. 동의 화면은 {@code consent}, 계정 고르기는 {@code account}, 승인 화면과 인증번호 요청 단추는 {@code request} 다. 그림 글자의
     * "다른 그림" 은 같은 칸을 다시 보이므로 접지 않는다(null).
     */
    private static String pressedKind(LoginStep step) {
        return switch (step) {
            case CONSENT -> LoginCardMarks.CONSENT;
            case ACCOUNT -> LoginCardMarks.ACCOUNT;
            case CAPTCHA -> null;
            default -> LoginCardMarks.REQUEST;
        };
    }


    /** 카드에 보인 판단을 지워 같은 지문의 화면도 다시 판단하게 한다. */
    private static void forgetShown(LoginEntry entry) {
        if (entry.shown != null) {
            entry.judges.forget(LoginJudging.printOf(entry, entry.shown.digest()));
            entry.shown = null;
        }
    }


    /**
     * 누르거나 다시 넣은 뒤의 판정으로 단계를 정하고 바뀐 화면을 바로 판단한다. 카드 상태 읽기와 같은 규칙이라 판단이 끝을 보면 끝이다.
     */
    private LoginCardState apply(LoginEntry entry, Judged judged) {
        entry.progress = judged.progress();
        entry.newPassword |= judged.form() != null && judged.form().newPassword();
        LoginCardState state = LoginCards.state(entry, judged.form(), logins.settle(entry, judged));
        return entry.finished ? state : logins.judgedEnd(entry, judging.card(entry, entry.judgedTab().tab(), judged.form(), state, true));
    }


    /** 진행 기록의 잠금을 3초까지 기다려 잡는다. 카드가 닫힌 기록이면 놓고 거절한다. 잡으면 진행 기록의 보존 시각을 갱신한다. */
    private LoginEntry waitLocked(LoginEntry entry) {
        if (!entry.lockSoon()) {
            throw BrowserLogins.busy(entry, "approval_locked");
        }
        if (entry.ended) {
            entry.lock.unlock();
            throw new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this login card is closed");
        }
        if (entry.pressedKind != null) {
            // 접힌 동안은 다른 누르기를 받지 않는다(설계 「PR11 접힌 줄과 서버 단계」)
            entry.lock.unlock();
            throw BrowserLogins.busy(entry, "approval_collapsed");
        }
        entry.retainedAt = clock.instant();
        return entry;
    }
}
