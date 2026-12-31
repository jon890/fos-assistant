package com.bifos.assistant.chat.conversation.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.bifos.assistant.chat.conversation.application.dto.OpenableConversationLabel;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ConversationAccessTest {

    private static final long OWNER = 1L;
    private static final long OTHER = 2L;
    private static final long CHAT = 7L;
    private static final UUID PUBLIC_ID = UUID.fromString("0190f5b4-0000-7000-8000-0000000000aa");

    private final ConversationRepository repository = mock(ConversationRepository.class);
    private final ConversationAccess access = new ConversationAccess(repository);


    @Test
    @DisplayName("열 수 있는 내 대화의 링크와 제목은 함께 읽고 남의 대화는 열지 않는다")
    void labelOfOwnConversationOnly() {
        Conversation conversation = conversation(ConversationPurpose.CHAT, "확인 중");
        when(repository.findByIdAndUserIdAndDeletedAtIsNull(CHAT, OWNER)).thenReturn(Optional.of(conversation));
        when(repository.findByIdAndUserIdAndDeletedAtIsNull(CHAT, OTHER)).thenReturn(Optional.empty());

        assertThat(access.openableLabel(OTHER, CHAT)).isEmpty();
        verifyNoInteractions(conversation);
        assertThat(access.openableLabel(OWNER, CHAT)).contains(new OpenableConversationLabel(PUBLIC_ID, "확인 중"));
        assertThat(access.openablePublicId(OWNER, CHAT)).contains(PUBLIC_ID);
    }


    @Test
    @DisplayName("지운 대화는 없고 점검 대화는 제목도 읽지 않는다")
    void excludesMissingAndCheckConversation() {
        when(repository.findByIdAndUserIdAndDeletedAtIsNull(CHAT, OWNER)).thenReturn(Optional.empty());
        assertThat(access.openableLabel(OWNER, CHAT)).isEmpty();
        Conversation check = conversation(ConversationPurpose.CHECK_RUN, "점검 이름");
        when(repository.findByIdAndUserIdAndDeletedAtIsNull(CHAT, OWNER)).thenReturn(Optional.of(check));
        assertThat(access.openableLabel(OWNER, CHAT)).isEmpty();
        verify(check, never()).title();
    }


    @Test
    @DisplayName("제목이 비었거나 암호문을 읽지 못하면 링크만 남기고 이름을 만들지 않는다")
    void keepsLinkWithoutReadableTitle() {
        Conversation conversation = conversation(ConversationPurpose.CHAT, "");
        when(repository.findByIdAndUserIdAndDeletedAtIsNull(CHAT, OWNER)).thenReturn(Optional.of(conversation));
        assertThat(access.openableLabel(OWNER, CHAT)).contains(new OpenableConversationLabel(PUBLIC_ID, null));
        when(conversation.title()).thenReturn(Conversation.UNREADABLE_TITLE);
        assertThat(access.openableLabel(OWNER, CHAT)).contains(new OpenableConversationLabel(PUBLIC_ID, null));
    }


    private static Conversation conversation(ConversationPurpose purpose, String title) {
        Conversation conversation = mock(Conversation.class);
        when(conversation.purpose()).thenReturn(purpose);
        when(conversation.publicId()).thenReturn(PUBLIC_ID);
        when(conversation.title()).thenReturn(title);
        return conversation;
    }
}
