package com.bifos.assistant.chat.turn.application.port;

import com.bifos.assistant.chat.turn.application.dto.OpenWork;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.List;

/**
 * 이 대화의 끝나지 않은 맡긴 일 목록과 그 일 하나 그만두기다(docs/features/chat/mid-turn-message/design.md 의 「책임과 경계」, 「맡긴 일 하나 그만두기」).
 *
 * <p>{@code chat} 은 일 카드를 저장하는 곳을 모른다. {@code connector.handoff} 가 일 카드와 화면의 두 그만두기 단추와 같은 서비스로 구현한다.
 */
public interface OpenWorksSource {

    /**
     * 끝나지 않은 맡긴 일이다. 다른 대화의 일은 넣지 않는다.
     *
     * @param currentRootExecutionId 지금 도는 turn 의 루트 실행. 그만두면 이 turn 까지 멈추는 카드는 뺀다. 없으면 null
     */
    List<OpenWork> openWorks(CurrentUser owner, Long conversationId, Long currentRootExecutionId);


    /**
     * 카드 열쇠가 가리키는 일 하나를 비서의 판단으로 그만둔다. 보낸 결제의 결과가 정해지지 않은 일은 그대로 둔다. 그 밖은 화면의 그만두기와 같다.
     *
     * @return 이번 요청으로 그만뒀으면 참. 이미 끝났거나, 승인 실행 중이거나, 보낸 결제가 남았거나, 모르는 열쇠면 거짓
     */
    boolean stop(CurrentUser owner, Long conversationId, String cardKey);
}
