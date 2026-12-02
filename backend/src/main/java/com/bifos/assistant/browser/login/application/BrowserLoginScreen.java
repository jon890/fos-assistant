package com.bifos.assistant.browser.login.application;

import com.bifos.assistant.browser.application.BrowserHumanHold;
import com.bifos.assistant.browser.login.domain.ApprovalScreen;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 진행 기록이 지키는 로그인 탭의 승인 화면을 승인 읽기 식으로 읽는다(docs/features/browser/in-chat-login/design.md 의 「PR6 승인 화면 읽기」,
 * 설계 DECISION23). 진행 기록의 단계가 {@code SETTLED} 일 때만 부른다. 읽은 글을 로그와 예외 메시지에 넣지 않는다. 트랜잭션 밖에서 부른다.
 */
@Service
@RequiredArgsConstructor
public class BrowserLoginScreen {

    private final BrowserLoginDriver driver;
    private final BrowserHumanHold humans;


    /** 그 탭의 승인 화면을 읽는다. 읽지 못하면 빈 값이고, 사람이 쥐고 있으면 {@code BROWSER_HUMAN_HELD} 다. */
    public Optional<ApprovalScreen> read(Long userId, String tab) {
        requireNotHeld(userId);
        return driver.onTab(userId, tab, connection -> LoginScreenScript.parse(
            BrowserLoginDriver.evaluate(connection, BrowserLoginDriver.isolatedContext(connection), LoginScreenScript.APPROVAL)));
    }


    private void requireNotHeld(Long userId) {
        if (humans.held(userId)) {
            throw new ApiException(ErrorCode.BROWSER_HUMAN_HELD, "user browser is held by a person");
        }
    }
}
