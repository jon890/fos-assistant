package com.bifos.assistant.chat.conversation.application;

import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 로그인이나 결제 카드를 마친 뒤 연 실행이 이어 가는 앞 실행을 읽는다. 결제의 같은 구매 판정과 할 일 결과의 거슬러 찾기가 함께 쓴다.
 *
 * <p>번호는 화면이 보낸 값일 수 있다. 같은 사용자의 같은 대화인지는 부르는 쪽이 본다.
 */
@Component
@RequiredArgsConstructor
public class ContinuedRuns {

    private final ExecutionQuestions questions;
    private final ChatMessageRepository messages;


    /** 카드 글이 연 실행이면 그 글에 적힌 실행들이고, 질문 없이 이어 갔거나 카드에서 그만둔 뒤의 마무리 답을 쓰는 실행이면 저장해 둔 앞 실행이다. 이어 간 실행이 아니면 비어 있다. */
    public Set<Long> idsOf(AgentExecution run) {
        return run.questionMessageId() == null ? questions.continuedFrom(run.id()).map(Set::of).orElse(Set.of())
            : messages.findById(run.questionMessageId()).map(ChatMessage::continuedExecutionIds).orElse(Set.of());
    }
}
