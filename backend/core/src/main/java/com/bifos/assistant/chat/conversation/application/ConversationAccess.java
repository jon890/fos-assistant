package com.bifos.assistant.chat.conversation.application;

import com.bifos.assistant.chat.conversation.application.dto.OpenableConversationLabel;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 대화의 주인인지 판정한다.
 *
 * <p>대화와 그 첨부가 모두 이 판정 하나를 거친다. 남의 대화는 없는 대화와 같은 응답을 준다.
 */
@Component
@RequiredArgsConstructor
public class ConversationAccess {

    private final ConversationRepository conversations;


    /** 그 대화가 점검 종류(옛 점검 대화나 점검 자리)인가. 지운 대화도 본다. 없는 대화는 거짓이다. */
    public boolean isCheck(Long conversationId) {
        return conversationId != null
            && conversations.findById(conversationId).map(conversation -> conversation.purpose().isCheck()).orElse(false);
    }


    /** 그 사용자가 화면에서 열 수 있는 대화면 공개 번호다. 남의 대화, 지운 대화, 점검 종류는 비어 있다. 링크를 응답에 넣기 전에 쓴다. */
    public Optional<UUID> openablePublicId(Long userId, Long conversationId) {
        return openableConversation(userId, conversationId).map(Conversation::publicId);
    }


    /** 화면에서 열 수 있는 대화의 링크와 제목이다. 제목을 읽지 못해도 대화 링크는 남긴다. */
    public Optional<OpenableConversationLabel> openableLabel(Long userId, Long conversationId) {
        return openableConversation(userId, conversationId).map(conversation -> {
            String title = conversation.title();
            String label = title == null || title.isBlank() || Conversation.UNREADABLE_TITLE.equals(title) ? null : title;
            return new OpenableConversationLabel(conversation.publicId(), label);
        });
    }


    private Optional<Conversation> openableConversation(Long userId, Long conversationId) {
        if (userId == null || conversationId == null) {
            return Optional.empty();
        }
        return conversations.findByIdAndUserIdAndDeletedAtIsNull(conversationId, userId)
            .filter(conversation -> !conversation.purpose().isCheck());
    }


    public Conversation requireOwn(CurrentUser user, Long conversationId) {
        return conversations
            .findByIdAndUserIdAndDeletedAtIsNull(conversationId, user.id())
            .orElseThrow(ConversationAccess::notFound);
    }


    /** 사진 upload 동안 장수 확인과 저장을 직렬화할 대화 행을 잠근다. */
    public Conversation requireOwnForUpload(CurrentUser user, Long conversationId) {
        return conversations
            .findActiveByIdAndUserIdForUpload(conversationId, user.id())
            .orElseThrow(ConversationAccess::notFound);
    }


    /**
     * 주인의 지우지 않은 대화를 쓰기 잠금으로 읽는다. 대화 삭제가 이 줄을 고치는 동안은 그 커밋을 기다리고, 먼저 잠그면 삭제가 이 트랜잭션의
     * 커밋을 기다린다. 상품 고르기 카드의 고르기와 취소가 삭제와 차례를 맞추고, 고르기가 메시지를 남길 때도 같은 잠금을 다시 얻는다. 공유
     * 잠금으로 시작하면 그 메시지 저장이 쓰기 잠금으로 바꾸려다 다른 공유 잠금과 교착한다.
     */
    public Conversation requireOwnForMessageWrite(CurrentUser user, Long conversationId) {
        return conversations.findByIdForMessageWrite(conversationId)
            .filter(found -> found.userId().equals(user.id()) && found.deletedAt() == null)
            .orElseThrow(ConversationAccess::notFound);
    }


    /**
     * 주인의 지우지 않은 대화를 쓰기 잠금으로 읽는다. 삭제와 주인 조건을 잠그는 SQL 이 거르므로, 같은 트랜잭션에서 앞서 읽어 둔 대화가 그 뒤 다른 요청에서 지워졌어도
     * 없는 대화로 본다. {@link #requireOwnForMessageWrite} 는 번호로만 잠가 이미 읽어 둔 지우기 전 객체를 돌려줄 수 있다.
     */
    public Conversation requireOwnActiveForUpdate(CurrentUser user, Long conversationId) {
        return conversations.findActiveForUpdate(conversationId, user.id()).orElseThrow(ConversationAccess::notFound);
    }


    /** 공개 식별자로 주인의 대화를 찾는다. 번호로 찾을 때와 같은 응답으로 숨긴다. */
    public Conversation requireOwn(CurrentUser user, UUID publicId) {
        return conversations
            .findByPublicIdAndUserIdAndDeletedAtIsNull(publicId, user.id())
            .orElseThrow(ConversationAccess::notFound);
    }


    /** 컨트롤러가 공개 식별자를 서비스가 받는 대화 번호로 바꿀 때 쓴다. */
    public Long requireOwnId(CurrentUser user, UUID publicId) {
        return requireOwn(user, publicId).id();
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist");
    }
}
