package com.bifos.assistant.browser.login.application;

import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.browser.login.application.dto.LoginCardTick;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 접힌 카드({@code WORKING})를 테스트 안에서 뒤 따라가기 한 번으로 펼친다. 누르기 뒤의 단계를 보는 테스트가 쓴다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class CardFollows {

    /** 따라가기가 판단을 기다리는 차례의 상한이다. 대역 판단은 바로 끝나므로 넘으면 테스트가 잘못된 것이다. */
    private static final int MAX_TICKS = 50;


    /** 접혔으면 뒤 따라가기가 펼친 카드를, 아니면 받은 카드 그대로를 돌려준다. 따라가기가 그만 보면(기록이 닫힘) 받은 카드다. */
    static LoginCardState unfold(BrowserLogins logins, Long userId, UUID key, LoginCardState state) {
        if (state.step() != LoginStep.WORKING) {
            return state;
        }
        LoginCardFollow follow = new LoginCardFollow(logins, JudgeDoubles.NOW);
        for (int i = 0; i < MAX_TICKS; i++) {
            LoginCardTick seen = follow.tick(browser(userId), key);
            if (seen.kind() == LoginCardTick.Kind.GONE) {
                return state;
            }
            if (seen.kind() != LoginCardTick.Kind.WAIT) {
                return seen.state();
            }
        }
        throw new AssertionError("뒤 따라가기가 끝나지 않았다");
    }
}
