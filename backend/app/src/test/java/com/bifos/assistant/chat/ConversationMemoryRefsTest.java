package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.conversation.application.ConversationWriter;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.memory.application.dto.ConversationRef;
import com.bifos.assistant.memory.application.port.ConversationRefs;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 기억 출처 표시의 대화 링크가 요청자의 지우지 않은 대화만 풀고, 대화 화면이 그리는 대화방에만 공개 식별자를 주는 것을 고정한다. */
@BackendIntegrationTest
class ConversationMemoryRefsTest {

    private static final long OWNER_ID = 9311L;
    private static final long OTHER_ID = 9312L;

    @Autowired
    ConversationRefs refs;

    @Autowired
    ConversationWriter conversationWriter;

    @Autowired
    ConversationRepository conversations;


    @Test
    @DisplayName("대화방은 공개 식별자를, 지난 보통 대화는 식별자 없이 열 수 있다고 낸다")
    void roomGetsPublicIdAndPastChatGetsNone() {
        Conversation room = conversations.save(Conversation.startedForRoom(OWNER_ID, "", null, Instant.now()));
        Conversation chat = conversations.save(Conversation.startedBy(OWNER_ID, "", null, Instant.now()));

        assertThat(refs.openableBy(OWNER_ID, List.of(room.id(), chat.id())))
            .containsEntry(room.id(), new ConversationRef(room.publicId()))
            .containsEntry(chat.id(), new ConversationRef(null))
            .hasSize(2);
    }


    @Test
    @DisplayName("남의 대화, 지운 대화, 점검 자리, 없는 대화는 빠진다")
    void skipsOthersDeletedChecksAndMissing() {
        Conversation others = conversations.save(Conversation.startedBy(OTHER_ID, "", null, Instant.now()));
        Conversation deleted = conversations.save(Conversation.startedBy(OWNER_ID, "", null, Instant.now()));
        conversationWriter.deleteIfActive(deleted.id(), OWNER_ID, Instant.now());
        Conversation check = conversations.save(Conversation.startedForCheckRun(OWNER_ID, "", null, Instant.now()));

        assertThat(refs.openableBy(OWNER_ID, List.of(others.id(), deleted.id(), check.id(), Long.MAX_VALUE))).isEmpty();
        assertThat(refs.openableBy(OWNER_ID, List.of())).isEmpty();
    }
}
