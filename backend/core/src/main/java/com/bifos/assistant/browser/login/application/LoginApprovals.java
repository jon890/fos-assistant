package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.Judged;
import com.bifos.assistant.browser.login.application.dto.LoginCardMarks;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginTab;
import com.bifos.assistant.browser.login.application.dto.LoginValues;
import com.bifos.assistant.browser.login.domain.JudgeKeys;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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
    /**
     * 카드 단추를 누를 수 있는 단계다. 승인 기다림, 2단계 인증, 그림 글자(로그인 칸과 함께인 그림 글자 포함), 정보 제공 동의, 계정 고르기다. 누르는 단추는
     * 카드에 올린 번호뿐이다.
     */
    private static final Set<LoginStep> PRESSABLE_STEPS = Set.of(LoginStep.SETTLED, LoginStep.CODE, LoginStep.CAPTCHA, LoginStep.CREDENTIALS,
        LoginStep.WRONG, LoginStep.CONSENT, LoginStep.ACCOUNT);
    /** 같은 진행 기록의 다시 요청 사이의 최소 간격이다. 두 번 누른 것으로 승인 요청이 두 번 가지 않게 한다. */
    static final Duration RETRY_GAP = Duration.ofSeconds(10);

    private final BrowserLogins logins;
    private final LoginElements elements;
    private final LoginJudging judging;
    private final BrowserLoginDriver driver;
    private final SavedLoginFill fill;
    private final ProviderSteps steps;
    private final LoginCards cards;
    private final AccountPicks picks;
    private final BrowserRelogin relogin;
    private final Clock clock;


    /**
     * 카드 단추를 누른다. 진행 기록이 없거나, 끝났거나, 승인 기다림, 2단계 인증, 그림 글자 단계가 아니거나, 카드에 보인 번호가 아니면 누르지 않고 지금 상태를 돌려준다.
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
            LoginEntry.Pick pick = entry.actions.get(actionId);
            // 카드에 올린 단추(승인 화면, 2단계 인증 요청, 그림 글자의 "다른 그림", 동의 허용, 계정 항목)만 누른다
            if (entry.finished || entry.tab == null || !PRESSABLE_STEPS.contains(entry.step) || pick == null) {
                return LoginCards.state(entry, null);
            }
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
    public LoginCardState retry(Long userId, UUID key, String stuckTab) {
        Optional<LoginEntry> found = logins.entry(userId, key);
        if (found.isEmpty()) {
            return logins.view(userId, key, stuckTab);
        }
        LoginEntry entry = waitLocked(found.get());
        try {
            Instant now = clock.instant();
            if (!entry.finished && entry.tab != null && (entry.step == LoginStep.REJECTED || entry.step == LoginStep.RETURNED)
                && (entry.retriedAt == null || !entry.retriedAt.plus(RETRY_GAP).isAfter(now))) {
                entry.retriedAt = now;
                int before = entry.presses;
                if (entry.provider != null) {
                    // 간편 로그인의 계정 탭에서 만난 거부나 돌아옴이다. 원래 사이트 화면에 계정 사이트의 값을 넣지 않도록 고른 단추부터 다시 한다
                    return logins.collapse(entry, before, null, restartProvider(entry));
                }
                return logins.collapse(entry, before, LoginCardMarks.CREDENTIALS, again(entry));
            }
            // 승인 화면을 본 기록만 다시 요청한다. 로그인을 마치고 같은 주소에 머무는 화면은 처음부터 다시 하지 않는다
            if (entry.finished || entry.tab == null || entry.step != LoginStep.SETTLED || !(entry.approvalSeen || entry.expiredBack)
                || (entry.retriedAt != null && entry.retriedAt.plus(RETRY_GAP).isAfter(now))) {
                return LoginCards.state(entry, null);
            }
            entry.retriedAt = now;
            Optional<LoginEntry.Pick> resend = entry.expiredBack ? Optional.empty() : entry.resend();
            // 승인 기다림의 다시 요청은 사람이 다시 승인을 기다리는 단계로 돌아가므로 접지 않는다
            int before = entry.presses;
            if (resend.isPresent()) {
                return logins.collapse(entry, before, null, pressAndSettle(entry, resend.get()));
            }
            return logins.collapse(entry, before, null, restart(entry));
        } finally {
            entry.lock.unlock();
        }
    }


    /**
     * 사이트 거부나 글 없이 돌아온 카드의 "다시 해 보기" 다(설계 「PR11 다시 해 보기」). 로그인 탭을 처음 주소로 다시 열고 아이디와 비밀번호를 넣고 제출한다. 사이트
     * 거부는 그 사이트 줄의 저장값(확인 안 됨 포함)을 세지 않고 넣고, 넣을 값이 없으면 거부 문구를 둔 채 칸을 보인다. 글 없이 돌아옴은 카드 값이면 진행 기록이 든
     * 값을, 자동 로그인의 값이면 저장값을 넣고 1시간 3번에 센다. 상한이거나 넣을 값이 없으면 넣지 않고 칸을 보인다. 인증번호처럼 한 번 쓰고 지운 값은 다시 넣지
     * 않는다.
     */
    private LoginCardState again(LoginEntry entry) {
        Long userId = entry.userId;
        boolean rejected = entry.step == LoginStep.REJECTED;
        String message = entry.message;
        logins.pressing(entry);
        entry.forgetApproval();
        LoginForm.Progress fresh = driver.progress(userId, entry.tab.loginHost(), Optional.empty(), 0, Set.of());
        if (!driver.reopen(userId, entry.tab)) {
            return LoginCards.state(entry, null);
        }
        entry.progress = fresh;
        if (rejected) {
            entry.retryMessage = message;
        }
        Judged judged = driver.judge(userId, entry.tab, fresh);
        boolean fillable = judged.form() != null && (judged.step() == LoginStep.CREDENTIALS || judged.step() == LoginStep.USERNAME);
        boolean cardValues = !rejected && entry.password != null;
        if (fillable && !rejected && (cardValues || entry.savedValuesSite != null) && !relogin.countRetry(userId, entry.site)) {
            log.info("card retry reached the limit site={}", entry.site);
            fillable = false;
        }
        if (fillable && cardValues) {
            return refill(entry, judged);
        }
        if (fillable && (rejected || entry.savedValuesSite != null)) {
            Optional<Judged> filled = fill.card(entry, judged.form(), judged.step(), true);
            if (filled.isPresent()) {
                // 저장값으로 새로 넣었다. 카드에 앞서 넣은 값은 이번 로그인에 쓰지 않아 저장 후보에서 지운다. 남기면 로그인이 끝날 때 방금 쓴 저장값을 덮는다
                entry.wipe();
                entry.valuesAt = null;
                judged = filled.get();
            }
        }
        log.info("card retry site={} rejected={} step={}", entry.site, rejected, judged.step());
        return apply(entry, judged);
    }


    /**
     * 진행 기록이 든 카드 값 가운데 다시 연 화면에 있는 칸만 넣고 제출한다. 아이디를 먼저 받는 사이트면 다음 화면의 비밀번호 칸에 비밀번호를 넣는다({@link LoginCards}
     * 의 첫 제출과 같은 순서). 화면의 칸에 맞는 값이 없으면 넣지 않고 그 화면의 카드다.
     */
    private LoginCardState refill(LoginEntry entry, Judged judged) {
        List<String> fields = judged.form().cardFields(judged.step());
        Optional<LoginValues> values = held(entry, fields);
        if (values.isEmpty()) {
            return apply(entry, judged);
        }
        LoginCardState state = fillHeld(entry, values.get());
        if (!fields.equals(List.of("username")) || entry.finished || entry.progress.submitted().isEmpty()) {
            return state;
        }
        if (state.step() == LoginStep.JUDGING) {
            // 아이디 뒤 화면의 판단이 뒤에서 돈다. 새 판단을 부르지 않고 그 판단이 끝나기를 기다려 카드를 다시 만든다
            judging.nowOn(entry, entry.working().tab());
            state = logins.viewTab(entry, entry.userId);
        }
        Optional<LoginValues> password = held(entry, List.of("password"));
        if (!entry.finished && password.isPresent() && state.fields().equals(List.of("password"))) {
            return fillHeld(entry, password.get());
        }
        password.ifPresent(LoginValues::wipe);
        return state;
    }


    /** 고른 값을 넣고 제출한다. 넘긴 복사본은 넣은 뒤 지운다. */
    private LoginCardState fillHeld(LoginEntry entry, LoginValues values) {
        try {
            return logins.fillAndApply(entry, entry.userId, values);
        } finally {
            values.wipe();
        }
    }


    /** 진행 기록이 든 카드 값 가운데 고른 칸의 복사본이다. 칸 하나라도 값이 없으면 비어 있다. 부르는 쪽이 넣은 뒤 지운다. */
    private static Optional<LoginValues> held(LoginEntry entry, List<String> fields) {
        Map<String, byte[]> values = new HashMap<>();
        for (String kind : fields) {
            byte[] value = "username".equals(kind) ? entry.username : "password".equals(kind) ? entry.password : null;
            if (value == null || value.length == 0) {
                values.values().forEach(copy -> Arrays.fill(copy, (byte)0));
                return Optional.empty();
            }
            values.put(kind, value.clone());
        }
        return values.isEmpty() ? Optional.empty() : Optional.of(new LoginValues(values));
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
            Optional<Judged> filled = fill.card(entry, judged.form(), judged.step());
            if (filled.isPresent()) {
                // 저장값으로 새로 넣었다. 카드에 앞서 넣은 값은 이번 로그인에 쓰지 않아 저장 후보에서 지운다. 넣은 저장 아이디는 가리기용으로 남는다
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
        LoginCardState offered = entry.provider != null || judged.form() == null ? state
            : cards.offer(entry.userId, entry.site, state, judged.form(), false, LoginJudging.providers(entry, entry.shown), true);
        // 앞서 본 판단은 승인 화면의 것이다. 다시 연 로그인 화면을 바로 판단해 그 화면의 단추로 선택지를 고른다
        return judging.card(entry, entry.working().tab(), offered, true);
    }


    /** 사람이 고른 단추를 누르고 단계가 바뀔 때까지 기다린다. 누르기 직전 확인이 어긋나면 누르지 않고 다시 읽은 상태를 돌려준다. */
    private LoginCardState pressAndSettle(LoginEntry entry, LoginEntry.Pick pick) {
        LoginTab tab = entry.working();
        logins.pressing(entry);
        if (!elements.press(entry.userId, tab, pick.doc(), pick.element())) {
            log.info("card approval press skipped site={}", entry.site);
            // 화면이 바뀌어 누르지 않았다. 숨은 요소가 끼어 번호만 밀리면 지문이 같아 옛 번호의 판단이 다시 나오므로, 그 판단을 지우고 1초를 기다리지 않고 지금 화면을 바로 판단한다
            forgetShown(entry);
            return judging.card(entry, tab.tab(), LoginCards.state(entry, null), true);
        }
        log.info("card approval pressed site={}", entry.site);
        if (!pick.account().isEmpty() && entry.provider != null) {
            // 사람이 고른 계정 항목이다. 로그인이 끝나면 방식과 함께 이 계정을 기억한다(설계 「PR9 동의와 계정 고르기」)
            picks.macs(entry.userId, pick.account()).ifPresent(macs -> entry.provider.chosenAccount = macs);
        }
        if (entry.step == LoginStep.CODE) {
            // 사람이 고른 인증번호 요청이다. 다음 아이디나 비밀번호 제출까지 서버가 바뀐 화면의 요청 단추를 스스로 누르지 않는다(스펙 DECISION54)
            entry.requestedAt = entry.submits;
            entry.requestedLabel = pick.element().label();
        }
        // 다시 보내기처럼 같은 문서의 남은 시간만 바뀌면 지문이 같아 앞 판단의 시계를 쓰게 된다. 누른 화면의 판단을 지워 바뀐 화면을 다시 판단한다
        forgetShown(entry);
        // 사람이 고른 단추로 바뀐 화면이다. 로그인 칸이 보여도 시간 지남이 아니라 그 화면의 단계다. 다시 승인 화면이면 다시 본 것으로 둔다
        entry.approvalSeen = false;
        return apply(entry, steps.afterFill(entry, driver.settle(entry.userId, tab, entry.progress)));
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
            entry.judges.forget(JudgeKeys.of(entry.shown.digest(), entry.presses));
            entry.shown = null;
        }
    }


    /** 누르거나 다시 넣은 뒤의 판정으로 단계를 정하고 바뀐 화면을 바로 판단한다. 카드 상태 읽기와 같은 규칙이다. */
    private LoginCardState apply(LoginEntry entry, Judged judged) {
        entry.progress = judged.progress();
        entry.newPassword |= judged.form() != null && judged.form().newPassword();
        LoginCardState state = LoginCards.state(entry, judged.form(), logins.settle(entry, judged));
        return entry.finished ? state : judging.card(entry, entry.working().tab(), state, true);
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
        if (entry.pressedKind != null) {
            // 접힌 동안은 다른 누르기를 받지 않는다(설계 「PR11 접힌 줄과 서버 단계」)
            entry.lock.unlock();
            throw BrowserLogins.busy();
        }
        entry.touchedAt = clock.instant();
        return entry;
    }
}
