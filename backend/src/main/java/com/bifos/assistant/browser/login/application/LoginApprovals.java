package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.domain.ApprovalScreen;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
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

    /** 2초마다 오는 상태 읽기와 부딪힐 때 잠금을 기다리는 시간이다. */
    private static final Duration LOCK_WAIT = Duration.ofSeconds(3);
    /** 같은 진행 기록의 다시 요청 사이의 최소 간격이다. 두 번 누른 것으로 승인 요청이 두 번 가지 않게 한다. */
    static final Duration RETRY_GAP = Duration.ofSeconds(10);

    private final BrowserLogins logins;
    private final BrowserLoginScreen screen;
    private final BrowserLoginDriver driver;
    private final SavedLoginFill fill;
    private final ProviderSteps steps;
    private final LoginCards cards;
    private final Clock clock;


    /**
     * 카드 단추를 누른다. 진행 기록이 없거나, 끝났거나, 휴대폰 승인을 기다리는 중이 아니거나, 카드에 보인 번호가 아니면 누르지 않고 지금 상태를 돌려준다.
     *
     * @throws ApiException 잠금을 3초 안에 잡지 못하면 {@code BROWSER_LOGIN_BUSY}, 카드가 닫혔으면 {@code CONVERSATION_NOT_FOUND}, 사람이 쥐고
     * 있으면 {@code BROWSER_HUMAN_HELD}
     */
    public LoginCardState action(Long userId, UUID key, String stuckTab, String actionId) {
        Optional<LoginEntry> found = logins.entry(userId, key);
        if (found.isEmpty()) {
            return logins.view(userId, key, stuckTab);
        }
        LoginEntry entry = waitLocked(found.get());
        try {
            ApprovalScreen.Button button = entry.actions.get(actionId);
            if (entry.finished || entry.tab == null || entry.step != LoginStep.SETTLED || button == null) {
                return LoginCards.state(entry, null);
            }
            return pressAndSettle(entry, button);
        } finally {
            entry.lock.unlock();
        }
    }


    /**
     * 시간이 지난 승인을 다시 요청한다. 승인 화면에 다시 보내는 단추가 있으면 그것을 누르고, 없으면 로그인 화면으로 다시 가서 처음부터 한다(저장한 값이
     * 있으면 그 값으로, 없으면 카드가 칸을 다시 보인다). 같은 진행 기록에서 10초 안에 다시 오면 아무것도 하지 않고 지금 상태를 돌려준다.
     *
     * @throws ApiException {@link #action} 과 같다
     */
    public LoginCardState retry(Long userId, UUID key, String stuckTab) {
        Optional<LoginEntry> found = logins.entry(userId, key);
        if (found.isEmpty()) {
            return logins.view(userId, key, stuckTab);
        }
        LoginEntry entry = waitLocked(found.get());
        try {
            Instant now = clock.instant();
            // 승인 화면을 본 기록만 다시 요청한다. 로그인을 마치고 같은 주소에 머무는 화면은 처음부터 다시 하지 않는다
            if (entry.finished || entry.tab == null || entry.step != LoginStep.SETTLED || !(entry.approvalSeen || entry.expiredBack)
                || (entry.retriedAt != null && entry.retriedAt.plus(RETRY_GAP).isAfter(now))) {
                return LoginCards.state(entry, null);
            }
            entry.retriedAt = now;
            if (!entry.expiredBack) {
                Optional<ApprovalScreen> read = screen.read(userId, entry.working().tab());
                Optional<ApprovalScreen.Button> resend = read.filter(each -> each.approval(entry.approvalSeen))
                    .flatMap(each -> each.buttons().stream().filter(ApprovalScreen.Button::resend).findFirst());
                if (resend.isPresent()) {
                    entry.approvalOrigin = read.get().timeOrigin();
                    return pressAndSettle(entry, resend.get());
                }
            }
            return restart(entry);
        } finally {
            entry.lock.unlock();
        }
    }


    /** 로그인 화면으로 돌아가 처음부터 한다. 로그인 칸이 이미 보이면 그 화면을 쓰고, 아니면 로그인 탭을 처음 주소로 다시 연다. */
    private LoginCardState restart(LoginEntry entry) {
        Long userId = entry.userId;
        if (entry.provider != null) {
            return restartProvider(entry);
        }
        LoginForm.Progress fresh = driver.progress(userId, entry.tab.loginHost(), Optional.empty(), 0, Set.of());
        Judged judged = driver.judge(userId, entry.tab, fresh);
        if ((judged.form() == null || judged.form().cardFields(judged.step()).isEmpty()) && !driver.reopen(userId, entry.tab)) {
            return LoginCards.state(entry, null);
        }
        entry.progress = fresh;
        entry.forgetApproval();
        judged = driver.judge(userId, entry.tab, fresh);
        if (judged.form() != null && (judged.step() == LoginStep.CREDENTIALS || judged.step() == LoginStep.USERNAME)) {
            Optional<Judged> filled = fill.card(userId, entry.tab, entry.site, judged.form(), judged.step());
            if (filled.isPresent()) {
                // 저장값으로 새로 넣었다. 카드에 앞서 넣은 값은 이번 로그인에 쓰지 않아 저장 후보에서 지운다
                entry.wipe();
                entry.valuesAt = null;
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
        entry.forgetApproval();
        entry.wipe();
        entry.valuesAt = null;
        Optional<Judged> again = steps.again(entry);
        log.info("card provider login restarted site={} pressed={}", entry.site, again.isPresent());
        if (again.isPresent()) {
            return logins.applied(entry, again.get());
        }
        Judged judged = driver.judge(entry.userId, entry.working(), entry.progress);
        entry.step = judged.step();
        // 다시 연 화면에 같은 글의 단추가 없다. 기억한 방식이 있어도 선택지를 다시 보인다
        entry.methodMissing = entry.provider == null;
        LoginCardState state = LoginCards.state(entry, judged.form());
        return entry.provider != null || judged.form() == null ? state
            : cards.offer(entry.userId, entry.site, state, judged.form(), false, entry.tab.tab(), true);
    }


    /** 사람이 고른 단추를 누르고 단계가 바뀔 때까지 기다린다. 누르기 직전 확인이 어긋나면 누르지 않고 다시 읽은 상태를 돌려준다. */
    private LoginCardState pressAndSettle(LoginEntry entry, ApprovalScreen.Button button) {
        LoginTab tab = entry.working();
        if (!screen.press(entry.userId, tab, entry.approvalOrigin, button, entry.approvalSeen)) {
            log.info("card approval press skipped site={}", entry.site);
            return LoginCards.state(entry, null, entry.show(tab.tab(), screen.read(entry.userId, tab.tab())));
        }
        log.info("card approval pressed site={}", entry.site);
        // 사람이 고른 단추로 바뀐 화면이다. 로그인 칸이 보여도 시간 지남이 아니라 그 화면의 단계다. 다시 승인 화면이면 다시 본 것으로 둔다
        entry.approvalSeen = false;
        return apply(entry, steps.afterFill(entry, driver.settle(entry.userId, tab, entry.progress)));
    }


    /** 누르거나 다시 넣은 뒤의 판정으로 단계를 정한다. 카드 상태 읽기와 같은 규칙이다. */
    private LoginCardState apply(LoginEntry entry, Judged judged) {
        entry.progress = judged.progress();
        entry.newPassword |= judged.form() != null && judged.form().newPassword();
        return LoginCards.state(entry, judged.form(), logins.settle(entry, judged));
    }


    /** 진행 기록의 잠금을 3초까지 기다려 잡는다. 카드가 닫힌 기록이면 놓고 거절한다. 잡으면 사람의 마지막 요청 때를 바꾼다. */
    private LoginEntry waitLocked(LoginEntry entry) {
        boolean locked;
        try {
            locked = entry.lock.tryLock(LOCK_WAIT.toMillis(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            locked = false;
        }
        if (!locked) {
            throw new ApiException(ErrorCode.BROWSER_LOGIN_BUSY, "a card login is in progress");
        }
        if (entry.ended) {
            entry.lock.unlock();
            throw new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this login card is closed");
        }
        entry.touchedAt = clock.instant();
        return entry;
    }
}
