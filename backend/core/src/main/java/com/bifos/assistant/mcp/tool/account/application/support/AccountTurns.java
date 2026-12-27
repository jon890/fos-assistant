package com.bifos.assistant.mcp.tool.account.application.support;

import com.bifos.assistant.chat.turn.application.TurnQuestions;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 계좌를 바꾸거나 카드를 띄우는 도구가 사람이 보낸 turn 의 루트 실행에서만 돌게 한다. */
@Component
@RequiredArgsConstructor
public class AccountTurns {

    public static final String NOT_HUMAN_TURN = "사용자가 직접 쓴 메시지로 시작한 대화에서만 한다. 아무것도 바꾸지 않았다.";

    private final TurnQuestions questions;


    /** 그 turn 에서 사용자가 직접 쓴 글이다. 맡긴 실행, 대화 밖 실행, 질문 없는 turn, 단추나 서버가 넣은 글뿐인 turn 은 빈 값이다. */
    public Optional<String> typed(McpCaller caller) {
        AgentExecution origin = caller.originExecution();
        if (origin.parentExecutionId() != null || origin.conversationId() == null) {
            return Optional.empty();
        }
        return questions.typedByUser(origin.id(), caller.user().id());
    }
}
