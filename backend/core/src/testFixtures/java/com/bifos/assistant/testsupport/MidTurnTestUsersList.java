package com.bifos.assistant.testsupport;

import com.bifos.assistant.chat.turn.application.port.MidTurnTestUsers;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 백엔드 통합 테스트가 자기 테스트 사용자에게만 답 중 글 판단을 켜는 목록이다({@link IntegrationTestDoubles} 의 빈). 기능 설정은 끈 채 둔다
 * (docs/features/chat/mid-turn-message/design.md 의 「검증 전략」).
 */
public class MidTurnTestUsersList implements MidTurnTestUsers {

    private final Set<Long> enabled = ConcurrentHashMap.newKeySet();


    @Override
    public boolean contains(Long userId) {
        return enabled.contains(userId);
    }


    public void enable(Long userId) {
        enabled.add(userId);
    }


    public void clear() {
        enabled.clear();
    }
}
