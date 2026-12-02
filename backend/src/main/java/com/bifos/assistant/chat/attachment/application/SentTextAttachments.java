package com.bifos.assistant.chat.attachment.application;

import com.bifos.assistant.chat.attachment.config.AttachmentProperties;
import com.bifos.assistant.chat.attachment.domain.ChatAttachment;
import com.bifos.assistant.chat.attachment.infra.AttachmentStore;
import com.bifos.assistant.chat.attachment.infra.ChatAttachmentRepository;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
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
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 사용자가 보낸 글을 원문 그대로 TXT 문서 첨부로 저장한다. {@code agent_delegate} 의 {@code with_user_message} 가 쓴다
 * (docs/features/connectors/career-evidence/design.md 의 「근거를 맡기는 길」).
 *
 * <p>원문은 모델의 출력을 지나지 않는다. 메시지 본문을 UTF-8 로 인코딩해 그대로 쓰고, 첨부는 그 메시지에 묶어 화면에 「보낸 글.txt」
 * 칩으로 보인다. 저장 경로, 보관 기간, 사용자별 마운트는 대화 문서 첨부와 같다. 맡길 대상의 권한은 부르는 쪽이 먼저 확인한다.
 */
@Service
@RequiredArgsConstructor
public class SentTextAttachments {

    /** 원문 첨부의 올린 이름이다. */
    public static final String NAME = "보낸 글.txt";

    private static final String TYPE = "text/plain";

    private final ChatMessageRepository messages;
    private final ChatAttachmentRepository attachments;
    private final AttachmentStore store;
    private final AttachmentProperties properties;
    private final PlatformTransactionManager transactions;
    private final Clock clock;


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
        ChatMessage message = messages.findById(messageId)
            .filter(it -> conversationId.equals(it.conversationId()) && it.role() == MessageRole.USER)
            .filter(it -> ownerUserId.equals(it.senderUserId()))
            .orElseThrow(() -> new ApiException(ErrorCode.VALIDATION_FAILED, "there is no user message to pass"));
        byte[] body = message.content().getBytes(StandardCharsets.UTF_8);
        ChatAttachment saved = existing(conversationId, messageId, body).orElseGet(() -> save(message, ownerUserId, body));
        return AttachmentStore.agentConversationDirectory(properties.agentRoot(), ownerUserId, conversationId)
            + "/" + saved.storedName();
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
