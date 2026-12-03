package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.login.application.dto.LoginPage;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginSites;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.util.Optional;
import java.util.function.Supplier;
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
     * 막 연 탭이 자리를 잡을 때까지 기다린 뒤 지금 주소와 로그인 카드를 낼 화면인지다. 읽지 못하면 빈 값이다. 사이트 연결이 쓴다(chat-service-connection 설계
     * 「PR2 연결 도구」 의 3). 던지지 않는다.
     */
    public Optional<LoginPage> settle(Long userId, String tab) {
        return judged(() -> driver.settle(userId, tab));
    }


    /** 그 탭의 지금 주소와 로그인 카드를 낼 화면인지다. 기다리지 않는다. 읽지 못하면 빈 값이다. 던지지 않는다. */
    public Optional<LoginPage> read(Long userId, String tab) {
        return judged(() -> driver.inspect(userId, tab));
    }


    private static Optional<LoginPage> judged(Supplier<Optional<LoginForm>> reading) {
        try {
            return reading.get().filter(form -> form != null && !form.url().isEmpty())
                .map(form -> new LoginPage(form.url(), form.host(), asks(form)));
        } catch (RuntimeException ex) {
            log.debug("login page read failed kind={}", ex.getClass().getSimpleName());
            return Optional.empty();
        }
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
