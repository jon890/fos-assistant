package com.bifos.assistant.chat.purge.application.service;

import com.bifos.assistant.worklog.application.WorkLogResults;
import com.bifos.assistant.chat.purge.application.port.ConversationActionPurge;
import com.bifos.assistant.chat.purge.application.port.ConversationNativeResultPurge;
import com.bifos.assistant.chat.purge.application.port.ConversationOfferPurge;
import com.bifos.assistant.chat.purge.application.port.ConversationSuggestionPurge;
import com.bifos.assistant.chat.purge.application.port.ConversationSubtaskPurge;
import com.bifos.assistant.chat.attachment.application.ChatContentMutationCoordinator;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.artifact.infra.repository.ChatArtifactRepository;
import com.bifos.assistant.chat.contentdraft.infra.repository.ContentDraftRepository;
import com.bifos.assistant.chat.contentdraft.infra.repository.ContentDraftCreationRequestRepository;
import com.bifos.assistant.chat.contentdraft.domain.entity.ContentDraftCreationRequest;
import com.bifos.assistant.chat.contentdraft.infra.repository.ContentDraftRevisionRepository;
import com.bifos.assistant.chat.attachment.infra.repository.ChatAttachmentRepository;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.application.FoundLinks;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.usage.subagent.application.ConversationExecutionPurge;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * 지운 대화 하나의 본문을 데이터베이스에서 한 트랜잭션으로 지운다(ADR-20261008 / conversation-purge).
 *
 * <p>대화 줄을 메시지 저장과 같은 쓰기 잠금으로 잡는다. 늦게 끝난 실행이 메시지를 남기는 중이면 그 커밋을 기다리고, 먼저 잡으면
 * 그 저장이 이 커밋 뒤에 정리된 대화를 보고 거절된다. 파일과 Hermes session 은 부르는 {@link ConversationPurger} 가 먼저 지운다.
 */
@Component
@RequiredArgsConstructor
class ConversationPurgeWriter {

    private final ConversationRepository conversations;
    private final ChatMessageRepository messages;
    private final PendingMessageStore pendingMessages;
    private final FoundLinks foundLinks;
    private final ChatAttachmentRepository attachments;
    private final ChatArtifactRepository artifacts;
    private final ConversationExecutionPurge executions;
    private final ConversationActionPurge actions;
    private final ConversationSuggestionPurge suggestions;
    private final ConversationOfferPurge offers;
    private final ConversationNativeResultPurge nativeResults;
    private final ConversationSubtaskPurge subtasks;
    private final ChatContentMutationCoordinator mutations;
    private final ContentDraftRepository drafts;
    private final ContentDraftCreationRequestRepository creationRequests;
    private final ContentDraftRevisionRepository revisions;
    private final WorkLogResults workLogs;


    /**
     * 그 대화의 본문을 지우고 지운 시각을 적는다.
     *
     * @return 지웠으면 참. 이미 정리했거나 지운 대화가 아니면 거짓
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public boolean purge(Long conversationId, Instant now) {
        mutations.requireParticipant(conversationId);
        Conversation conversation = conversations.findByIdForMessageWrite(conversationId).orElse(null);
        if (conversation == null || conversation.deletedAt() == null || conversation.purgedAt() != null) {
            return false;
        }
        pendingMessages.clear(conversationId);
        // 사용자 정리처럼 대화 지우기를 거치지 않고 온 대화도 여기서 비운다(스펙 agent-found-image DECISION16).
        foundLinks.clear(conversationId);
        creationRequests.findByConversationIdOrderByIdAsc(conversationId).forEach(ContentDraftCreationRequest::markGone);
        creationRequests.flush();
        revisions.deleteForConversation(conversationId);
        drafts.deleteForConversation(conversationId);
        attachments.deleteAllOf(conversationId);
        artifacts.deleteAllOf(conversationId);
        messages.clearReplacesOf(conversationId);
        messages.deleteAllOf(conversationId);
        executions.eraseBodies(conversationId);
        nativeResults.eraseBodies(conversationId);
        subtasks.deleteSubtasks(conversationId);
        actions.eraseBodies(conversationId, now);
        suggestions.eraseSuggestions(conversationId);
        offers.eraseOffers(conversationId);
        // 작업 기록은 줄을 남기고 그 대화에서 생긴 줄의 원문만 지운다(ADR-20261203 / work-log).
        workLogs.eraseConversation(conversation.publicId());
        return conversations.markPurged(conversationId, now) == 1;
    }
}
