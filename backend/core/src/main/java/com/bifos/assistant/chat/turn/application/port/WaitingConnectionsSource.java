package com.bifos.assistant.chat.turn.application.port;

import com.bifos.assistant.chat.turn.application.dto.WaitingNotice;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.Optional;

/**
 * 이 대화에서 플러그인을 쓸 준비가 끝나면 이어 가려고 기다리던 일이다(docs/features/connectors/chat-service-connection/design.md 의 「준비를 기다렸다가 이어 가기」).
 *
 * <p>{@code chat} 은 연결 카드를 저장하는 곳을 모른다. {@code connector.ready} 가 구현한다.
 */
public interface WaitingConnectionsSource {

    /** 이 대화에서 기다리는 일을 비서에게 알리는 글이다. 기다리는 일이 없으면 빈 값이다. 읽기만 하고 기다림을 끝내지 않는다. */
    Optional<WaitingNotice> notice(CurrentUser owner, Long conversationId);


    /** 비서가 그 글을 받았다. 이어서 할지는 비서가 정하므로 서버의 기다림을 끝낸다. 이미 끝난 것은 그대로 둔다. */
    void told(WaitingNotice notice);


    /** 그 글을 받은 비서의 답이 실패했다. 기다리던 일을 저절로 이어서 하지 않았다는 알림 줄을 남긴다. */
    void failedAfterTold(WaitingNotice notice);
}
