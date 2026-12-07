package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.chat.turn.application.port.MidTurnTestUsers;
import com.bifos.assistant.chat.turn.config.MidTurnProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 「이 사용자에게 답 중 글 판단이 켜졌나」 를 정하는 하나뿐인 자리다(docs/features/chat/mid-turn-message/design.md 의 「검증 전략」, 스펙
 * DECISION22).
 *
 * <p>판단, 도는 실행에 넣기(「지금 반영」 포함), 맡긴 일 구역이 모두 이것을 본다. 설정이 켜졌거나 테스트 지원 목록에 그 사용자가 있으면 참이다.
 */
@Component
@RequiredArgsConstructor
public class MidTurnSwitch {

    private final LiveProperties<MidTurnProperties> properties;
    private final ObjectProvider<MidTurnTestUsers> testUsers;


    public boolean enabledFor(Long userId) {
        if (properties.current().enabled()) {
            return true;
        }
        return userId != null && testUsers.orderedStream().anyMatch(listed -> listed.contains(userId));
    }


    public MidTurnProperties properties() {
        return properties.current();
    }
}
