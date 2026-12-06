package com.bifos.assistant.chat.turn.application.port;

import com.bifos.assistant.chat.turn.application.dto.WaitingAsk;
import java.util.List;

/**
 * 대화에서 맡은 에이전트가 일 카드에 올려 사람의 답을 기다리는 질문을 내는 port 다(docs/features/agent/delegated-ask/design.md 의 「비서 쪽에 보이는
 * 것」).
 *
 * <p>{@code chat} 은 질문을 저장하는 곳을 모른다. {@code orchestration} 이 구현하고, 대화 turn 의 지시가 입력창 글이 그 질문의 답인지 비서가 판단하도록
 * 넣는다(스펙 DECISION12).
 */
public interface WaitingAsksSource {

    /**
     * @param userId 대화의 주인. 다른 사용자의 줄은 빠진다
     * @return 올린 순서의 질문. 없으면 빈 목록
     */
    List<WaitingAsk> waiting(Long userId, Long conversationId);
}
