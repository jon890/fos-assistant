package com.bifos.assistant.chat.attachment.application;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.attachment.application.dto.SentTextHandover;
import com.bifos.assistant.chat.attachment.config.AttachmentProperties;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.attachment.infra.AttachmentStore;
import com.bifos.assistant.chat.attachment.infra.repository.ChatAttachmentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사용자가 보낸 글을 원문 그대로 TXT 문서 첨부로 저장한다. {@code agent_delegate} 의 {@code with_user_message} 가 쓴다
 * (docs/features/connectors/career-evidence/design.md 의 「근거를 맡기는 길」).
 *
 * <p>원문은 모델의 출력을 지나지 않는다. 메시지 본문에서 비서가 쓴 제안의 시작 글만 빼고 UTF-8 로 인코딩해 그대로 쓰고, 첨부는 그 메시지에 묶어 화면에 「보낸 글.txt」
 * 칩으로 보인다. 저장 경로, 보관 기간, 사용자별 마운트는 대화 문서 첨부와 같다.
 *
 * <p>대상 에이전트가 요청자 소유의 비공개 에이전트인지 먼저 본다(ADR-091). 지금의 위임 대상 사용 권한과 별도로 적용하며, 이 확인을
 * 통과하기 전에는 첨부를 만들거나 다시 쓰거나 경로를 넘기지 않는다. 저장하지 못하면 맡기지 않게 거절한다. 모델이 원문을 대신 옮겨
 * 적게 두지 않으려는 것이다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SentTextAttachments {

    /** 원문 첨부의 올린 이름이다. */
    public static final String NAME = "보낸 글.txt";

    private static final String TYPE = "text/plain";

    static final String NOT_PRIVATE = "사용자가 보낸 글의 원문은 요청자의 비공개 에이전트에게만 넘길 수 있습니다.";
    static final String NO_USER_MESSAGE = "이 실행에는 사용자가 보낸 글이 없어 원문을 넘길 수 없습니다.";
    static final String NOT_SAVED = "사용자가 보낸 글을 저장하지 못해 맡기지 않았습니다.";

    private final AgentRepository agents;
    private final ConversationRepository conversations;
    private final ExecutionQuestions questions;
    private final ChatMessageRepository messages;
    private final ChatAttachmentRepository attachments;
    private final AttachmentStore store;
    private final AttachmentProperties properties;
    private final PlatformTransactionManager transactions;
    private final Clock clock;


    /**
     * 루트 실행이 받은 사용자 메시지를 원문 파일로 넘긴다. 권한을 확인한 뒤에만 첨부를 만들거나 다시 쓴다.
     *
     * @param userId 요청자
     * @param conversationId 이 호출을 낳은 실행의 대화
     * @param rootExecutionId 그 실행 트리의 루트
     * @param agentCode 맡길 에이전트
     * @param serverFailureNext 저장에 실패했을 때 모델이 해 볼 다음 방법
     */
    public SentTextHandover handOver(
        Long userId, Long conversationId, Long rootExecutionId, String agentCode, String serverFailureNext) {
        Optional<Agent> target = agents.findByCode(agentCode).filter(agent -> !agent.isDeleted());
        if (target.isEmpty() || !target.get().acceptsAttachmentsFrom(userId)) {
            return SentTextHandover.rejected("NOT_ALLOWED", NOT_PRIVATE, "원문을 넘기지 않았다고 사용자에게 알린다");
        }
        Optional<Long> messageId = sourceMessageId(userId, conversationId, rootExecutionId);
        if (messageId.isEmpty()) {
            return missingSource();
        }
        try {
            return SentTextHandover.ofFile(pathOf(userId, conversationId, messageId.get()));
        } catch (ApiException ex) {
            log.warn("could not store the sent text rootExecutionId={} code={}", rootExecutionId, ex.code());
            return SentTextHandover.rejected("NOT_SAVED", NOT_SAVED, serverFailureNext);
        }
    }


    /** 첨부를 만들지 않고 원문을 넘길 수 있는지 확인한다. */
    public Optional<SentTextHandover> planProblem(Long userId, Long conversationId, Long rootExecutionId, List<Agent> targets) {
        if (targets.stream().anyMatch(agent -> agent.isDeleted() || !agent.acceptsAttachmentsFrom(userId))) {
            return Optional.of(SentTextHandover.rejected("NOT_ALLOWED", NOT_PRIVATE, "모든 단계를 요청자 소유의 비공개 에이전트에게 맡긴다"));
        }
        return sourceMessageId(userId, conversationId, rootExecutionId).isEmpty() ? Optional.of(missingSource()) : Optional.empty();
    }


    private Optional<Long> sourceMessageId(Long userId, Long conversationId, Long rootExecutionId) {
        if (conversationId == null || rootExecutionId == null
            || conversations.findByIdAndUserIdAndDeletedAtIsNull(conversationId, userId).isEmpty()) {
            return Optional.empty();
        }
        return questions.messageIdOf(rootExecutionId).flatMap(id -> userMessage(userId, conversationId, id)).map(ChatMessage::id);
    }


    private static SentTextHandover missingSource() {
        return SentTextHandover.rejected("INVALID_INPUT", NO_USER_MESSAGE, "with_user_message 없이 맡긴다");
    }


    /**
     * 그 메시지의 원문 첨부가 실행 공간에서 보이는 경로다. 같은 원문을 담은 첨부가 이미 있으면 그것을 쓰고, 없으면 만든다.
     *
     * <p>같은 이름의 첨부라도 사용자가 올린 다른 파일일 수 있어 내용까지 같아야 다시 쓴다. 한 서버를 전제로 같은 실행의 동시 호출을
     * JVM 안에서 줄 세운다.
     *
     * @param ownerUserId 메시지를 보낸 사용자. 요청자다
     * @param conversationId 요청자가 주인인 대화
     * @param messageId 루트 실행이 받은 사용자 메시지
     * @throws ApiException 그 대화의 그 사용자 메시지가 아니면 {@code VALIDATION_FAILED}, 저장하지 못하면 {@code INTERNAL_ERROR}
     */
    public synchronized String pathOf(Long ownerUserId, Long conversationId, Long messageId) {
        ChatMessage message = userMessage(ownerUserId, conversationId, messageId).orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED, "there is no user message to pass"));
        byte[] body = message.saidByUser().orElseThrow().getBytes(StandardCharsets.UTF_8);
        ChatAttachment saved = existing(conversationId, messageId, body).orElseGet(() -> save(message, ownerUserId, body));
        return AttachmentStore.agentConversationDirectory(properties.agentRoot(), ownerUserId, conversationId)
            + "/" + saved.storedName();
    }


    /** 사용자의 말이 든 메시지만 준다. 비서가 쓴 제안의 시작 글뿐이면 넘길 원문이 없다({@link ChatMessage#saidByUser}). */
    private Optional<ChatMessage> userMessage(Long userId, Long conversationId, Long messageId) {
        return messages.findById(messageId)
            .filter(it -> conversationId.equals(it.conversationId()) && it.role() == MessageRole.USER)
            .filter(it -> userId.equals(it.senderUserId()) && it.saidByUser().isPresent());
    }


    private Optional<ChatAttachment> existing(Long conversationId, Long messageId, byte[] body) {
        Instant now = clock.instant();
        return attachments.findByConversationIdOrderByMessageIdAscPositionAsc(conversationId).stream()
            .filter(it -> messageId.equals(it.messageId()) && NAME.equals(it.originalName()) && TYPE.equals(it.contentType()))
            .filter(it -> it.isVisible() && it.expiresAt().isAfter(now) && it.byteSize() == body.length)
            .filter(it -> sameBody(it, body))
            .findFirst();
    }


    private boolean sameBody(ChatAttachment attachment, byte[] body) {
        try (InputStream in = store.open(attachment)) {
            return Arrays.equals(in.readAllBytes(), body);
        } catch (IOException | RuntimeException ex) {
            return false;
        }
    }


    /**
     * 행을 만들어 번호를 얻고 파일을 쓴 뒤 메시지 끝자리에 묶는다. 한 트랜잭션이라 실패하면 행이 남지 않고, 쓴 파일은 지운다.
     */
    private ChatAttachment save(ChatMessage message, Long ownerUserId, byte[] body) {
        Instant now = clock.instant();
        ChatAttachment[] written = new ChatAttachment[1];
        try {
            return new TransactionTemplate(transactions).execute(status -> {
                List<ChatAttachment> onMessage = attachments.findByConversationIdOrderByMessageIdAscPositionAsc(message.conversationId())
                    .stream()
                    .filter(it -> message.id().equals(it.messageId()))
                    .toList();
                int position = onMessage.stream().mapToInt(ChatAttachment::position).max().orElse(-1) + 1;
                ChatAttachment attachment = attachments.save(ChatAttachment.of(
                    message.conversationId(), ownerUserId, NAME, TYPE, body.length,
                    now.plus(Duration.ofDays(properties.retentionDays()))));
                attachment.nameStoredFile(AttachmentStore.storedName(attachment.id(), "txt"));
                attachments.flush();
                store.save(attachment, new ByteArrayInputStream(body));
                written[0] = attachment;
                if (attachments.attachToMessageAtPosition(message.id(), message.conversationId(), attachment.id(), position) != 1) {
                    throw new ApiException(ErrorCode.INTERNAL_ERROR, "could not attach the sent text");
                }
                return attachment;
            });
        } catch (RuntimeException ex) {
            if (written[0] != null) {
                deleteQuietly(written[0]);
            }
            throw ex instanceof ApiException api ? api : new ApiException(ErrorCode.INTERNAL_ERROR, "could not store the sent text", ex);
        }
    }


    private void deleteQuietly(ChatAttachment attachment) {
        try {
            store.delete(attachment);
        } catch (RuntimeException ignored) {
            // 쓰다 남은 파일을 지우지 못해도 원래 실패를 그대로 올린다. 행이 없으므로 화면과 실행 입력에는 나오지 않는다.
        }
    }
}
