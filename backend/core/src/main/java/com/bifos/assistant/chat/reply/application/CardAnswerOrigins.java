package com.bifos.assistant.chat.reply.application;

import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.PendingMessage;
import com.bifos.assistant.chat.conversation.domain.PendingMessages;
import com.bifos.assistant.chat.reply.domain.AnswerBlocks;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 화면이 질문 카드의 답이라고 표시한 글이 정말 열린 카드의 답인지 보고, 카드를 띄운 실행을 찾는다
 * (docs/features/admin/usage-daily-quota/design.md 의 "시작 종류"). 표시만 믿으면 새 요청에 표시를 붙여 하루 한도를 지날 수 있다.
 */
@Service
@RequiredArgsConstructor
public class CardAnswerOrigins {

    /** 화면이 카드를 닫는 기한과 같다(open-ask-cards 스펙 REQ1). */
    static final Duration OPEN = Duration.ofHours(24);

    private final OpenAsks openAsks;
    private final PendingMessageStore pendingMessages;
    private final Clock clock;


    /** {@link #executionOf(Long, Long, Long, String, PendingMessages)} 와 같고 대기 줄을 읽어서 본다. */
    public Optional<Long> executionOf(Long conversationId, Long askMessageId, Long replyMessageId, String text) {
        if (conversationId == null || askMessageId == null) {
            return Optional.empty();
        }
        return executionOf(conversationId, askMessageId, replyMessageId, text, pendingMessages.read(conversationId));
    }


    /**
     * 카드가 이 대화의 것이고, 기한이 지나지 않았고, 아직 답하지 않았고, 글이 그 카드의 답 꼴일 때만 그 실행이다. 대기 줄에서 기다리는 답도 답한 것으로 본다.
     *
     * <p>저장하면 그 카드가 답한 것이 되는 글만 받는다. 그 답을 가리킨 답장이거나, 가리킨 메시지 없이 카드 바로 다음에 놓일 내 글이다({@code AskAnswers} 의 규칙). 그 밖의 글을
     * 받으면 카드가 열린 채 남아 같은 카드로 몇 번이든 이어 하기로 지난다.
     *
     * @param askMessageId 카드가 든 답의 번호. 카드의 답이 아니면 null 이다
     * @param replyMessageId 글이 답장으로 가리킨 메시지. 없으면 null 이다
     * @param queue 지금의 대기 줄. 대기 줄에 더하는 쪽은 줄을 잠근 채 읽은 값을 준다. 그래야 같은 카드의 답 둘이 함께 와도 하나만 지난다
     * @return 하나라도 어긋나면 비어 있다. 부르는 쪽은 그 글을 새 요청으로 다룬다
     */
    public Optional<Long> executionOf(Long conversationId, Long askMessageId, Long replyMessageId, String text, PendingMessages queue) {
        if (conversationId == null || askMessageId == null || replyMessageId != null && !replyMessageId.equals(askMessageId)) {
            return Optional.empty();
        }
        return openAsks.unanswered(conversationId, askMessageId, clock.instant().minus(OPEN))
            .filter(found -> replyMessageId != null || found.nextIsOpen() && queue.isEmpty())
            .filter(found -> {
                List<String> waiting = queue.items().stream()
                    .filter(item -> askMessageId.equals(item.replyMessageId())
                        || Objects.equals(item.followed().executionId(), found.executionId()))
                    .map(PendingMessage::content)
                    .toList();
                return found.asks().stream()
                    .filter(ask -> waiting.stream().noneMatch(answer -> AnswerBlocks.answers(ask, answer).isPresent()))
                    .anyMatch(ask -> AnswerBlocks.answers(ask, text).isPresent());
            })
            .map(found -> found.executionId());
    }
}
