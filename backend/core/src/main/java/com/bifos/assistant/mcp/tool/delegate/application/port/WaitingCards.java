package com.bifos.assistant.mcp.tool.delegate.application.port;

import com.bifos.assistant.mcp.tool.delegate.application.dto.WaitingCard;
import java.util.List;

/**
 * 대화에서 사용자를 기다리는 카드를 읽는다(docs/features/browser/browser-lock/design.md 의 「이 대화에 남은 카드(REQ19)」).
 *
 * <p>카드는 {@code connector} 가 갖고 {@code mcp} 가 그보다 아래라 이 인터페이스를 두고 {@code connector} 가 구현한다.
 */
public interface WaitingCards {

    /**
     * 그 사용자의 그 대화에 열린 카드다. 비서의 답이 직접 띄운 카드와 맡긴 일이 띄운 카드가 모두 든다. 맡은 에이전트의 질문은 맡긴 일의 상태에 이미 있어 넣지 않는다.
     */
    List<WaitingCard> open(Long userId, Long conversationId);
}
