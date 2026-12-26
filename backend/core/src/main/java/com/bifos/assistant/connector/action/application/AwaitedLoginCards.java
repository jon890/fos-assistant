package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 사람이 카드를 두고 다른 일로 넘어갔는지 본다. 카드 뒤에 글을 보냈으면 넘어간 것이다. 다만 비서가 그 글을 카드의 로그인에 대한 말로 읽었으면 그 글까지는 세지
 * 않는다(docs/features/browser/browser-lock/design.md 의 "열린 로그인 카드의 교체").
 *
 * <p>기록은 메모리에만 둔다. 서버가 다시 뜨면 카드 뒤의 글을 모두 세므로, 저절로 이어 가지 않는 쪽으로 돌아간다.
 */
@Component
@RequiredArgsConstructor
public class AwaitedLoginCards {

    /** 닫힌 카드의 기록을 치우는 나이다. 열린 로그인 카드는 이보다 먼저 닫힌다. */
    private static final Duration FORGET = Duration.ofDays(1);

    private final ChatMessageRepository messages;
    private final Map<UUID, Instant> until = new ConcurrentHashMap<>();


    /** 사람이 그 카드의 로그인을 기다린다. {@code askedAt} 에 보낸 글까지는 다른 일로 넘어간 것으로 세지 않는다. */
    public void await(ConnectorAction card, Instant askedAt) {
        until.values().removeIf(at -> at.isBefore(askedAt.minus(FORGET)));
        until.put(card.publicId(), askedAt);
    }


    /** 사람이 그 카드의 로그인을 기다린다고 한 뒤 다른 글을 보내지 않았는가. */
    public boolean awaited(ConnectorAction card) {
        return until.containsKey(card.publicId()) && !movedOn(card);
    }


    /** 그 카드를 띄운 뒤 주인이 그 대화에 메시지를 보냈는가. 카드를 두고 대화로 넘어갔다는 뜻이다. */
    public boolean movedOn(ConnectorAction card) {
        Instant shown = card.handoff().at();
        Instant asked = until.get(card.publicId());
        return messages.existsByConversationIdAndRoleAndSenderUserIdAndCreatedAtAfter(card.conversationId(), MessageRole.USER, card.userId(),
            asked != null && asked.isAfter(shown) ? asked : shown);
    }
}
