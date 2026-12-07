package com.bifos.assistant.testsupport;

import com.bifos.assistant.chat.turn.application.port.MidTurnTestUsers;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

/**
 * 기능 설정을 끈 채 뜬 테스트 서버에서 사용자마다 답 중 글 판단을 켜고 끈다(docs/features/chat/mid-turn-message/design.md 의 「검증 전략」).
 *
 * <p>브라우저 테스트와 E2E 는 서버 하나를 나눠 쓴다. 전체 설정을 바꾸면 병렬로 도는 테스트끼리 섞이므로, 판단을 보는 테스트만 자기 사용자를 켠다. 백엔드
 * 통합 테스트는 테스트 지원 경로를 켜지 않으므로 {@link MidTurnTestUsersList} 빈을 쓴다.
 */
@RestController
@RequestMapping("/api/v1/test-support/mid-turn")
@RequiredArgsConstructor
@ConditionalOnProperty(name = "assistant.test-support.enabled", havingValue = "true")
public class MidTurnTestUsersController implements MidTurnTestUsers {

    private final CurrentUserProvider currentUser;
    private final Set<Long> enabled = ConcurrentHashMap.newKeySet();


    @PutMapping("/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void enableMe() {
        enable(currentUser.require().id());
    }


    @DeleteMapping("/me")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disableMe() {
        enabled.remove(currentUser.require().id());
    }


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
