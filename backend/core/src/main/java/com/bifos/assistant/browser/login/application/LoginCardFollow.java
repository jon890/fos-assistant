package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.LoginCardMarks;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.application.dto.LoginCardTick;
import com.bifos.assistant.browser.login.application.dto.LoginCardTick.Kind;
import com.bifos.assistant.browser.login.application.port.LoginCardSignals;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import java.time.Duration;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 카드가 접힌({@code WORKING}) 동안 서버가 뒤에서 로그인을 따라간다(docs/features/browser/in-chat-login/design.md 의 「PR11 접힌 줄과 서버 단계」, 설계
 * DECISION71). 1초마다 진행 기록의 잠금을 잡을 수 있을 때만 카드 읽기와 같은 코드({@link BrowserLogins#viewTab})로 판단을 단계로 바꾸고, 끝이면 저장한 뒤
 * {@link LoginCardSignals#finished} 를, 사람이 할 단계면 누른 종류를 지우고 {@link LoginCardSignals#reopened} 를 부른다. 웹의 읽기에 기대지 않으므로
 * 사람이 대화를 떠나도 로그인이 이어진다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class LoginCardFollow {

    /** 누르기를 받은 뒤 정해지기를 기다리는 상한이다. 아이디를 먼저 받는 화면의 가장 긴 보통 길(105초)에 여유를 둔 값이다(설계 DECISION72). */
    static final Duration LIMIT = Duration.ofSeconds(120);
    /** 따라가기 간격이다. */
    static final Duration TICK = Duration.ofSeconds(1);
    /** 따라가기가 멈춰 카드를 펼칠 때 잠금을 기다리는 상한이다. 요청이 잠금을 쥐고 있으면 그 요청이 카드를 정한다. */
    private static final Duration GIVE_UP_WAIT = Duration.ofSeconds(5);
    /** 사람이 값을 보낸 누르기의 종류다. */
    private static final Set<String> FILL_KINDS = Set.of(LoginCardMarks.CREDENTIALS, LoginCardMarks.CODE, LoginCardMarks.ANSWER);

    private final BrowserLogins logins;
    private final BackgroundTasks tasks;


    /** 그 넘기기의 접힌 카드를 뒤에서 따라가기 시작한다. 결과는 {@code signals} 로 알린다. */
    public void start(Long userId, UUID key, LoginCardSignals signals) {
        tasks.start("login-card-follow", () -> run(userId, key, signals));
    }


    private void run(Long userId, UUID key, LoginCardSignals signals) {
        try {
            LoginCardTick seen = LoginCardTick.of(Kind.WAIT);
            while (seen.kind() == Kind.WAIT) {
                BrowserLoginDriver.sleep(TICK);
                seen = tick(userId, key);
            }
            if (seen.kind() == Kind.DONE) {
                signals.finished(key, userId);
            } else if (seen.kind() == Kind.REOPENED) {
                LoginCardState state = seen.state();
                signals.reopened(key, userId, state.step(), state.siteMessage(), state.siteName());
            }
        } catch (RuntimeException ex) {
            log.warn("login card follow failed kind={}", ex.getClass().getSimpleName());
            giveUp(userId, key);
        }
    }


    /**
     * 따라가기가 예상 밖 예외로 멈췄다. 접힌 카드가 기록이 닫힐 때까지 바쁨으로 남지 않게 120초가 지난 때처럼 승인 패널 없는 {@code SETTLED} 로 펼친다. 알림은 보내지
     * 않는다. 웹이 다음 읽기에서 펼친 카드를 본다.
     */
    void giveUp(Long userId, UUID key) {
        Optional<LoginEntry> found = logins.entry(userId, key);
        if (found.isEmpty()) {
            return;
        }
        LoginEntry entry = found.get();
        try {
            if (!entry.lock.tryLock(GIVE_UP_WAIT.toMillis(), TimeUnit.MILLISECONDS)) {
                return;
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            return;
        }
        try {
            if (!entry.ended && !entry.finished && entry.pressedKind != null) {
                reopened(entry, logins.stall(entry));
            }
        } catch (RuntimeException ex) {
            log.warn("login card follow could not reopen kind={}", ex.getClass().getSimpleName());
        } finally {
            entry.lock.unlock();
        }
    }


    /** 접힌 진행 기록을 한 번 본다. 잠금을 잡을 수 없으면 기다린다. */
    LoginCardTick tick(Long userId, UUID key) {
        Optional<LoginEntry> found = logins.entry(userId, key);
        if (found.isEmpty()) {
            return LoginCardTick.of(Kind.GONE);
        }
        LoginEntry entry = found.get();
        if (!entry.lock.tryLock()) {
            return LoginCardTick.of(Kind.WAIT);
        }
        try {
            if (entry.ended || entry.pressedKind == null) {
                return LoginCardTick.of(Kind.GONE);
            }
            if (entry.finished) {
                entry.unfold();
                return new LoginCardTick(Kind.DONE, LoginCards.state(entry, null));
            }
            if (entry.pressedAt != null && !logins.now().isBefore(entry.pressedAt.plus(LIMIT))) {
                // 상한 안에 정해지지 않았다. 끝을 확인하지 못한 화면과 같게 승인 패널 없는 SETTLED 로 펼친다
                log.info("login card follow timed out site={}", entry.site);
                return reopened(entry, logins.stall(entry));
            }
            // 접은 요청이 이번 누르기의 판단으로 만든 카드가 있으면 그대로 쓰고, 판단 중이었으면 카드 읽기와 같은 코드로 다시 본다
            LoginCardState folded = entry.folded;
            entry.folded = null;
            LoginCardState state = folded != null && folded.step() != LoginStep.JUDGING ? folded : logins.viewTab(entry, userId);
            if (entry.finished || state.step() == LoginStep.DONE) {
                entry.unfold();
                return new LoginCardTick(Kind.DONE, LoginCards.state(entry, null));
            }
            if (state.step() == LoginStep.JUDGING) {
                return LoginCardTick.of(Kind.WAIT);
            }
            if (unsubmitted(entry, state)) {
                // 보낸 값이 제출되지 않아 같은 칸 화면 그대로다. 다시 열기 알림을 보내지 않고 접힘만 풀어, 웹의 다음 읽기가 넣던 칸을 그대로 보이게 한다
                entry.unfold();
                log.warn("login card follow unfolded without submit site={} step={}", entry.site, state.step());
                return new LoginCardTick(Kind.UNFOLDED, state);
            }
            return reopened(entry, state);
        } finally {
            entry.lock.unlock();
        }
    }


    /**
     * 값을 보낸 누르기가 접혔는데 다시 판단한 단계가 값을 보낸 때와 같고 그 뒤 제출이 없었는가. 그대로 다시 열면 사람이 넣던 칸이 빈 카드로 다시 뜬다.
     * 단추 누르기(간편 로그인, 동의, 계정, 인증번호 요청)는 제출이 없는 것이 보통이라 보지 않는다.
     */
    static boolean unsubmitted(LoginEntry entry, LoginCardState state) {
        LoginForm.Progress was = entry.progressAtPress;
        if (!FILL_KINDS.contains(entry.pressedKind) || was == null) {
            return false;
        }
        boolean sameStep = entry.stepAtPress == null ? !state.fields().isEmpty() : entry.stepAtPress == state.step();
        return sameStep && was.submitted().equals(entry.progress.submitted()) && was.submittedOrigin() == entry.progress.submittedOrigin();
    }


    private static LoginCardTick reopened(LoginEntry entry, LoginCardState state) {
        entry.unfold();
        log.info("login card reopened site={} step={}", entry.site, state.step());
        return new LoginCardTick(Kind.REOPENED, state);
    }
}
