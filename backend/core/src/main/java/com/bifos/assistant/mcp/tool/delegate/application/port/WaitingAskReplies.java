package com.bifos.assistant.mcp.tool.delegate.application.port;

import com.bifos.assistant.usage.tree.application.dto.RunOrigin;
import java.util.List;

/**
 * 사용자가 대화에 쓴 답을 맡은 에이전트의 질문에 넘긴다(docs/features/agent/delegated-ask/design.md 의 「대화로 답하기」).
 *
 * <p>카드 답과 같은 저장과 이어 가기를 쓴다. 그 일은 {@code connector} 가 갖고 {@code mcp} 가 그보다 아래라 이 인터페이스를 두고 {@code connector} 가
 * 구현한다.
 */
public interface WaitingAskReplies {

    /**
     * 질문에 답하고 멈춘 하위 작업을 이어 간다.
     *
     * @param questionMessageId 답을 넘기는 turn 을 연 사용자 글. 그 사용자가 그 대화에 질문이 올라온 뒤 쓴 글이어야 한다
     * @param askId 물은 실행 번호
     * @param replier 답을 넘기는 실행의 출처. 이어 가는 하위 작업이 참인 값을 물려받는다
     * @param answers 질문 순서대로, 질문마다 고른 값
     * @return 답을 받았으면 참. 그 글이 질문보다 먼저 왔거나 그 사용자의 글이 아니면 아무것도 바꾸지 않고 거짓이다
     * @throws com.bifos.assistant.shared.error.ApiException 요청자의 그 대화의 질문이 아니거나, 답의 모양이 틀리거나, 이미 답했거나 닫힌 질문이다
     */
    boolean reply(Long userId, Long conversationId, Long questionMessageId, RunOrigin replier, Long workId, Long askId, List<List<String>> answers);
}
