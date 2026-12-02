package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.domain.BlockedSites;
import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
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


    /**
     * 그 탭이 로그인 카드를 낼 화면인가. 읽지 못하면 거짓이다. 던지지 않는다.
     *
     * @param blockedSite 에이전트 도구가 읽지 않는 사이트라 읽기가 막혔는가. 그때는 「계정 로그인 화면」 묶음의 호스트만 본다
     */
    public boolean asksLogin(Long userId, String tab, boolean blockedSite) {
        try {
            return driver.inspect(userId, tab).filter(form -> asks(form, blockedSite)).isPresent();
        } catch (RuntimeException ex) {
            log.debug("login page check failed kind={}", ex.getClass().getSimpleName());
            return false;
        }
    }


    /**
     * 판정 식의 단계가 {@code CREDENTIALS} 이거나, 「계정 로그인 화면」 묶음의 호스트에서 {@code USERNAME} 이다. 이메일 칸 하나뿐인 보통 화면은 로그인으로
     * 보지 않는다. 막는 사이트는 그 묶음의 호스트만 신호를 내고, 같은 호스트의 계정 관리 화면은 단계가 {@code UNKNOWN} 이라 지금처럼 막힌다.
     */
    static boolean asks(LoginForm form, boolean blockedSite) {
        boolean account = BlockedSites.accountLogin(form.url());
        if (blockedSite && !account) {
            return false;
        }
        LoginStep step = form.step(LoginForm.Progress.FRESH);
        return step == LoginStep.CREDENTIALS || account && step == LoginStep.USERNAME;
    }
}
