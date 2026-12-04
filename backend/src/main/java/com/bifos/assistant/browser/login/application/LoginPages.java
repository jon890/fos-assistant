package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.time.Duration;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 에이전트 브라우저 도구가 이번 호출의 탭에서 로그인 화면을 만났는지 정한다(docs/features/browser/in-chat-login/design.md 의 「PR1 에이전트 도구의
 * 로그인 신호」, 설계 DECISION18). 판정 식만 돌리므로 칸의 값과 화면 글을 읽지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class LoginPages {

    private final BrowserLoginDriver driver;
    /** 방금 연 탭을 다시 읽는 간격과 그 상한이다. 테스트가 줄인다. */
    private Duration openedPoll = Duration.ofMillis(500);
    private Duration openedLimit = Duration.ofSeconds(5);


    /** 그 탭이 로그인 카드를 낼 화면인가. 읽지 못하면 거짓이다. 던지지 않는다. */
    public boolean asksLogin(Long userId, String tab) {
        try {
            return driver.inspect(userId, tab).filter(LoginPages::asks).isPresent();
        } catch (RuntimeException ex) {
            log.debug("login page check failed kind={}", ex.getClass().getSimpleName());
            return false;
        }
    }


    /**
     * 방금 연 탭이 로그인 카드를 낼 화면인가. 문서가 열리는 동안은 칸이 아직 없을 수 있어, 로그인 화면으로 판정되거나 다 읽은 같은 웹 화면을 두 번
     * 잇달아 읽을 때까지 상한 안에서 다시 읽는다. 읽지 못하면 거짓이다. 던지지 않는다.
     */
    public boolean opensLogin(Long userId, String tab) {
        long deadline = System.nanoTime() + openedLimit.toNanos();
        LoginForm last = null;
        try {
            while (System.nanoTime() < deadline) {
                Optional<LoginForm> form = driver.inspect(userId, tab).filter(read -> read.url().regionMatches(true, 0, "http", 0, 4));
                if (form.filter(LoginPages::asks).isPresent()) {
                    return true;
                }
                if (form.isPresent() && form.get().loaded() && form.get().equals(last)) {
                    return false;
                }
                last = form.orElse(null);
                Thread.sleep(openedPoll);
            }
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException ex) {
            log.debug("opened login page check failed kind={}", ex.getClass().getSimpleName());
        }
        return false;
    }


    /** 방금 연 탭을 다시 읽는 간격과 상한을 바꾼다. 테스트가 쓴다. */
    void openedTiming(Duration poll, Duration limit) {
        this.openedPoll = poll;
        this.openedLimit = limit;
    }


    /**
     * 판정 식의 단계가 {@code CREDENTIALS} 이거나, 계정 로그인 호스트에서 {@code USERNAME} 이다. 이메일 칸 하나뿐인 보통 화면은 로그인으로 보지
     * 않는다. 같은 호스트의 계정 관리 화면은 단계가 {@code UNKNOWN} 이라 신호를 내지 않는다.
     */
    static boolean asks(LoginForm form) {
        LoginStep step = form.step(LoginForm.Progress.FRESH);
        return step == LoginStep.CREDENTIALS || step == LoginStep.USERNAME && accountLogin(form.host());
    }


    /** 계정 로그인 호스트인가({@link LoginSites#accountLogin}). 아이디를 먼저 받는 화면도 로그인 화면으로 본다(설계 DECISION18). */
    public static boolean accountLogin(String host) {
        return LoginSites.accountLogin(host);
    }
}
