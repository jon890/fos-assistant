package com.bifos.assistant.chat.turn.application;

import com.bifos.assistant.chat.conversation.domain.SentParts;
import com.bifos.assistant.chat.reply.application.ReplyInput;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 사용자 메시지로 보낸 글이 어느 실행을 이어 가는지로, 그 답이 바깥 서비스를 보기만 할지 정한다(docs/features/agent/open-agent-tools/design.md 의 「제안만 하는 실행」).
 * 새로 보낸 글과 저장된 질문의 다시 시도가 같은 {@link SentParts} 를 여기에 넘긴다.
 *
 * <p>사용자가 직접 쓴 글과 새 일을 고른 단추는 쓰기를 연다. 하던 일을 이어 가는 글은 앞 실행이 사람이 시작해 쓸 수 있는 실행임을 확인했을 때만 연다. 확인하지 못하면 보기만 한다. 글의
 * 종류를 더하면 아래 switch 와 {@link ReplyInput#resumeViewOnly} 의 구현에서 정해야 한다.
 */
@Component
@RequiredArgsConstructor
class SentOrigins {

    private final UnattendedOrigins origins;
    private final ReplyInput replyInput;


    /** 합쳐 보낸 글이 하나라도 보기만 하는 일을 이어 가면 참이다. {@code parts} 가 null 이면 사용자가 직접 쓴 글뿐이다. */
    boolean viewOnly(CurrentUser user, Long conversationId, SentParts parts) {
        return parts != null && (parts.scheduled() || parts.parts().stream().anyMatch(part -> viewOnly(user, conversationId, part)));
    }


    private boolean viewOnly(CurrentUser user, Long conversationId, SentParts.Part part) {
        if (part.resume() != null) {
            return replyInput.resumeViewOnly(user, conversationId, part.resume());
        }
        return switch (part.source()) {
            case PERSON -> false;
            case CARD -> !origins.writable(user.id(), conversationId, part.originExecutionId());
            // 제안의 「시작하기」 는 사용자가 새 일을 고른 것이라 이어 가는 실행이 없다. 승인 카드의 「다시 시도」 에는 그 승인을 띄운 실행이 있다. 보드에서 누르면 글이 기본 대화로
            // 가서 그 실행이 다른 대화에 있을 수 있으므로 대화는 비교하지 않는다. 번호 없는 단추 글은 이미 쓰기를 열어, 번호를 지어 보내도 권한이 넓어지지 않는다
            case BUTTON -> part.originExecutionId() != null && !origins.writable(user.id(), part.originExecutionId());
        };
    }
}
