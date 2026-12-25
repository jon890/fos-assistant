package com.bifos.assistant.worktree.application;

import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.application.ConversationEntry;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.domain.type.TextSource;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.nextturn.application.dto.PendingAppend;
import com.bifos.assistant.connector.action.application.ApprovalAcknowledgeSteps;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionView;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.approval.application.ConnectorActionService;
import com.bifos.assistant.shared.contract.common.ChatPlace;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.worktree.application.dto.ApprovalRetryResult;
import com.bifos.assistant.worktree.application.dto.ApprovalRetryTarget;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.ObjectMapper;

/**
 * 실행하지 못한 승인의 「다시 시도」 다(docs/features/admin/eval-screen-actions/design.md 의 「다시 시도」, DECISION11, DECISION13). 대화 카드와 보드
 * 카드의 단추, 평가 문항의 {@code approval-retry} 가 이 동작 하나를 쓴다.
 *
 * <ol>
 * <li>대화가 요청자의 쓸 수 있는 대화인지 본다
 * <li>한 트랜잭션에서 승인 줄을 잠근 뒤 작업 트리에서 그 줄과 {@code retry} 를 찾는다. 대화 줄을 잠그고 글과 답장 대상을 대기 줄에 더한 뒤 승인 줄을 확인한다
 * <li>커밋한 뒤 화면 알림과 다음 turn 열기, 승인 줄의 닫힘 신호를 낸다
 * </ol>
 *
 * <p>{@code @Transactional} 을 붙이지 않는다. 붙이면 커밋 뒤 단계가 커밋 전에 돌아, 되돌린 글을 연 turn 이 찾는다.
 */
@Slf4j
@Service
public class ApprovalRetries {
    private final ConversationAccess access;
    private final ConversationEntry entry;
    private final ApprovalAcknowledgeSteps acknowledgements;
    private final WorkTreeService workTree;
    private final ConnectorActionService approvals;
    private final ChatMessageRepository messages;
    private final PendingMessageService pending;
    private final ObjectMapper json;
    private final TransactionTemplate transactions;


    public ApprovalRetries(
        ConversationAccess access,
        ConversationEntry entry,
        ApprovalAcknowledgeSteps acknowledgements,
        WorkTreeService workTree,
        ConnectorActionService approvals,
        ChatMessageRepository messages,
        PendingMessageService pending,
        ObjectMapper json,
        PlatformTransactionManager transactionManager) {
        this.access = access;
        this.entry = entry;
        this.acknowledgements = acknowledgements;
        this.workTree = workTree;
        this.approvals = approvals;
        this.messages = messages;
        this.pending = pending;
        this.json = json;
        this.transactions = new TransactionTemplate(transactionManager);
    }


    /**
     * 그 승인 줄을 다시 시도한다.
     *
     * @param conversationId 글을 보낼 대화의 공개 번호. 대화 카드면 그 대화, 보드 카드면 기본 대화다
     * @throws ApiException 대화가 없거나 남의 것이면 {@code CONVERSATION_NOT_FOUND}, 읽기 전용이면 {@code VALIDATION_FAILED}, 없는 줄과 남의 줄은
     * {@code CONNECTOR_ACTION_NOT_FOUND}, 다시 시도할 수 없으면 {@code CONNECTOR_ACTION_NOT_RETRYABLE}, 대기 줄이 가득 차면 {@code PENDING_QUEUE_FULL}
     */
    public ApprovalRetryResult retry(CurrentUser user, UUID actionId, UUID conversationId) {
        return retry(user, actionId, conversationId, false);
    }


    /** 품질 평가가 「다시 시도」 를 누른 것과 같다. 넣은 글을 평가로 표시해 이어지는 실행을 하루 한도에서 뺀다. */
    public ApprovalRetryResult retryInEvaluation(CurrentUser user, UUID actionId, UUID conversationId) {
        return retry(user, actionId, conversationId, true);
    }


    private ApprovalRetryResult retry(CurrentUser user, UUID actionId, UUID conversationId, boolean evaluation) {
        Conversation conversation = access.requireOwn(user, conversationId);
        entry.requireWritable(user, conversation.id());
        Committed committed = transactions.execute(status -> {
            // 승인 줄을 먼저 잠근 뒤 작업 트리를 읽는다. 두 번 누른 요청은 앞 요청이 커밋한 확인을 보고 거절된다.
            ConnectorAction locked = acknowledgements.lock(user, actionId);
            ApprovalRetryTarget target = ApprovalRetryText.find(workTree.of(user), actionId)
                .filter(ApprovalRetryTarget::retry)
                .orElseThrow(() -> new ApiException(ErrorCode.CONNECTOR_ACTION_NOT_RETRYABLE, "this connector action cannot be retried now"));
            ConnectorActionView shown = approvals.listForConversation(user, conversation.id()).stream()
                .filter(view -> view.actionId().equals(actionId))
                .findFirst()
                .orElse(null);
            String text = ApprovalRetryText.text(target, shown, json);
            // 대화 줄은 승인 줄 다음에 잠근다. 잠그는 SQL 이 지운 대화를 걸러, 그 사이 대화 지우기가 커밋됐으면 글도 확인도 남기지 않는다.
            // 작업 트리를 읽으며 대화를 이미 읽어 두었으므로 번호로만 잠그는 조회는 지우기 전 객체를 돌려줄 수 있다.
            access.requireOwnActiveForUpdate(user, conversation.id());
            // 글에는 모델이 쓴 인자 값이 들어간다. 사용자가 직접 쓴 글로 세지 않게 단추가 넣은 글로 표시하고, 그 승인을 띄운 실행을 함께 남긴다
            PendingAppend appended = pending.append(user, conversation.id(), text, replyOf(target, conversation), TextSource.BUTTON,
                locked.originExecutionId(), evaluation);
            return new Committed(appended, acknowledgements.acknowledge(locked));
        });
        try {
            pending.afterAppend(committed.appended());
        } catch (RuntimeException ex) {
            // 글은 대기 줄에 남아 다음 turn 이 가져간다. 오류로 올리면 다시 눌러 같은 글이 두 번 간다.
            log.warn("다시 시도 글을 넣은 뒤 보내기를 시작하지 못했다 conversationId={} kind={}", conversation.id(), ex.getClass().getSimpleName());
        }
        return new ApprovalRetryResult(committed.appended().added().id(), acknowledgements.published(committed.acknowledged()));
    }


    /** 그 작업의 대화 자리가 이 대화의 답이면 그 답 메시지 번호다. 아니면 답장 없이 보낸다. */
    private Long replyOf(ApprovalRetryTarget target, Conversation conversation) {
        ChatPlace place = target.item().chat();
        if (place == null || !conversation.publicId().equals(place.conversationId()) || place.executionId() == null) {
            return null;
        }
        return messages.findFirstByConversationIdAndExecutionIdAndRoleOrderByIdDesc(conversation.id(), place.executionId(), MessageRole.ASSISTANT)
            .map(ChatMessage::id)
            .orElse(null);
    }


    private record Committed(PendingAppend appended, ConnectorAction acknowledged) {
    }
}
