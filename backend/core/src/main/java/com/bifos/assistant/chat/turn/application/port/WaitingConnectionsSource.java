package com.bifos.assistant.chat.turn.application.port;

import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.Optional;
import java.util.Set;

/**
 * 이 대화에서 플러그인을 쓸 준비가 끝나면 이어 가려고 기다리던 일이다(docs/features/connectors/chat-service-connection/design.md 의 「준비를 기다렸다가 이어 가기」).
 *
 * <p>{@code chat} 은 연결 카드를 저장하는 곳을 모른다. {@code connector.ready} 가 구현한다.
 */
public interface WaitingConnectionsSource {

    /**
     * 사용자의 이번 글로 기다림이 끝나는 일을 비서에게 알리는 글이다. 새 질문을 저장하기 전에 부른다.
     *
     * @param current 이번 글 가운데 이미 저장된 메시지 번호. 앞선 글로 세지 않는다
     * @return 기다리던 일이 없거나 앞선 글에서 이미 알렸으면 빈 값
     */
    Optional<String> section(CurrentUser owner, Long conversationId, Set<Long> current);
}
