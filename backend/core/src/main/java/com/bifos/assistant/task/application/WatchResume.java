package com.bifos.assistant.task.application;

import com.bifos.assistant.chat.turn.application.OwnConversations;
import com.bifos.assistant.chat.conversation.application.TypedMessages;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.RoomResult;
import com.bifos.assistant.chat.conversation.domain.RoomResults;
import com.bifos.assistant.chat.conversation.domain.type.ConversationPurpose;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.turn.application.dto.PendingQueue;
import com.bifos.assistant.chat.nextturn.application.dto.PendingResumeCancelled;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.proactive.check.watch.application.WatchResults;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.ResumeItems;
import com.bifos.assistant.proactive.check.domain.WatchResult;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.ServiceTimeProperties;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ExternalData;
import com.bifos.assistant.task.application.dto.ResumeAnswer;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.application.dto.ResumeOutcome;
import com.bifos.assistant.task.domain.type.TaskKind;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import java.util.SortedMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 지켜보기 결과 메시지의 「이어서 하기」 다(docs/features/proactive/condition-watch/design.md 의 「이어서 하기」). 화면은 결과 메시지 번호만 보내고, 넣을 글은 서버가
 * 저장된 작업과 확인 줄에서 만든다.
 *
 * <p>시작한 표시는 그 확인 줄의 {@code resume_items} 항목 하나에 둔다. 사용자 줄 다음에 확인 줄을 잠그므로 두 번 눌러도 한 번만 넣는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class WatchResume {

    static final String HEADER = "[지켜보기 이어서 하기]";
    static final String ASK_AGAIN = "처음 부탁이 담긴 메시지가 지워졌거나 읽을 수 없다. 이어서 하지 않는다. 무엇이었는지 짐작하지도 않는다. 무엇을 할지 다시 말해 달라고 사용자에게 알린다.";
    /** 처음 부탁을 줄 수 없을 때 넣는 구역이다. */
    static final String ASK_AGAIN_SECTION = HEADER + "\n" + ASK_AGAIN + "\n\n";
    /** 외부 화면을 읽은 turn 은 구매로 등록하지 못해({@code PurchaseRequests#register}) 돈이 드는 일은 확인까지 함께 맡기게 한다. */
    static final String INSTRUCTION = "먼저 위에서 본 상태가 지금도 그런지 확인하고, 그대로면 처음 부탁에 적힌 다음 일을 이어서 한다. 달라졌으면 이어서 하지 않고 무엇이 달라졌는지 알린다. "
        + "다음 일이 구매, 예매, 주문서 준비면 이 확인도 직접 하지 않는다. 화면을 열거나 읽기 전에 agent_delegate_steps 의 단계 하나로 맡긴다. "
        + "purchase_scope 는 처음 부탁의 범위대로 고른다. 주문서나 결제 전까지만 해 달라고 했으면 PREPARE, 사거나 예매해 달라고 했으면 BUY 다. 부탁보다 넓히지 않는다. "
        + "그 단계의 task 에는 볼 곳과 처음 부탁의 조건(날짜, 좌석, 수량)을 빠짐없이 적고, 상태가 지금도 그런지 먼저 확인해 달라졌으면 아무것도 잡지 말고 알리라고 적는다. "
        + "예매와 결제는 지금처럼 승인을 받는다. 지켜보기는 켜진 채다. 하려던 일이 끝나면 지켜보기를 멈추는 방법을 한 줄로 알리고 스스로 멈추지 않는다.";
    private static final String MARK = "r1";
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");

    private final ChatMessageRepository messages;
    private final OwnConversations conversations;
    private final ProactiveCheckRepository checks;
    private final WatchResults results;
    private final TypedMessages typed;
    private final TaskRepository tasks;
    private final AppUserRepository users;
    private final PendingMessageService pending;
    private final ServiceTimeProperties serviceTime;
    private final TransactionTemplate transactions;
    private final Clock clock;


    /**
     * 그 결과를 이어서 한다. 기본 대화의 대기 줄에 정해 둔 글을 넣는다. 처음 부탁이 담긴 메시지가 하나라도 없으면 시작하지 않고 {@code REQUEST_GONE} 이다.
     *
     * @throws ApiException 요청자의 새 소식 메시지가 아니면 {@code CONVERSATION_NOT_FOUND}, 대기 줄이 가득 찼으면 {@code PENDING_QUEUE_FULL}
     */
    public ResumeAnswer resume(CurrentUser user, Long messageId) {
        ChatMessage message = messages.findById(messageId).filter(found -> found.role() == MessageRole.SYSTEM).orElseThrow(WatchResume::notFound);
        Conversation room = conversations.activeOf(user, List.of(message.conversationId())).get(message.conversationId());
        if (room == null || room.purpose() != ConversationPurpose.ROOM) {
            throw notFound();
        }
        ProactiveCheck check = checkOf(user.id(), message).orElseThrow(WatchResume::notFound);
        Task task = taskOf(user.id(), message).orElseThrow(WatchResume::notFound);
        if (requestOf(user.id(), task).isEmpty()) {
            return ResumeAnswer.of(ResumeOutcome.REQUEST_GONE);
        }
        if (!mark(user.id(), check.id(), true)) {
            return ResumeAnswer.of(ResumeOutcome.ALREADY_RUNNING);
        }
        try {
            PendingQueue queue = pending.enqueueResume(user, room.id(), "「" + task.title() + "」 이어서 해 줘", ResumeRef.watch(messageId));
            return new ResumeAnswer(ResumeOutcome.RESUMED, null, queue);
        } catch (RuntimeException ex) {
            mark(user.id(), check.id(), false);
            throw ex;
        }
    }


    /** 대기 줄의 글을 취소하면 다시 누를 수 있게 표시를 비운다. 취소 API 가 실패하지 않게 예외는 로그만 남긴다. */
    @EventListener
    public void onCancelled(PendingResumeCancelled event) {
        if (!event.resume().watch()) {
            return;
        }
        try {
            messages.findById(event.resume().messageId())
                .flatMap(message -> checkOf(event.userId(), message))
                .ifPresent(check -> mark(event.userId(), check.id(), false));
        } catch (RuntimeException ex) {
            log.warn("취소한 지켜보기 이어서 하기의 표시를 비우지 못했다 userId={} kind={}", event.userId(), ex.getClass().getSimpleName());
        }
    }


    /**
     * 그 글이 든 turn 입력에 넣을 구역이다. 사용자가 직접 쓴 처음 부탁의 원문과 정해진 지시만 감싸지 않는다. 모델이 쓴 지시문과 화면에서 읽은 글은 바깥 자료로 감싼다(rule-55).
     * 대기 줄에서 기다리는 사이 처음 부탁이 지워졌거나 기록을 찾지 못하면 다시 말해 달라는 지시만 넣는다.
     */
    String section(CurrentUser user, Long conversationId, ResumeRef ref) {
        ChatMessage message = messages.findById(ref.messageId()).filter(found -> conversationId.equals(found.conversationId())).orElse(null);
        Task task = message == null ? null : taskOf(user.id(), message).orElse(null);
        ProactiveCheck check = message == null ? null : checkOf(user.id(), message).orElse(null);
        WatchResult result = check == null ? null : results.resultOf(check).orElse(null);
        List<String> request = task == null || result == null ? List.of() : requestOf(user.id(), task);
        if (request.isEmpty()) {
            return ASK_AGAIN_SECTION;
        }
        String seen = "비서가 적은 확인 지시: " + task.instruction() + "\n확인한 때: " + WHEN.format(check.finishedAt().atZone(serviceTime.zone())) + "\n본 상태: " + result.state() + "\n알림 글: " + result.notice()
            + (result.source() == null ? "" : "\n출처: " + result.source());
        return HEADER + "\n사용자의 부탁(보낸 순서다. 뒤의 글이 앞의 글과 다르면 뒤의 글을 따른다)\n" + String.join("\n\n", request) + "\n\n지켜보기가 본 것\n" + ExternalData.wrap(seen) + "\n" + INSTRUCTION + "\n\n";
    }


    /** 그 결과 메시지를 이어서 하는 글이 대신하는 처음 부탁의 원문이다. 구매 담당에게 사용자의 요청으로 준다. */
    List<String> requestOf(Long userId, Long conversationId, ResumeRef ref) {
        return messages.findById(ref.messageId()).filter(found -> conversationId.equals(found.conversationId()))
            .flatMap(message -> taskOf(userId, message)).map(task -> requestOf(userId, task)).orElse(List.of());
    }


    /** 저장한 부탁의 원문이다. 보낸 순서다. 하나라도 지워졌거나 읽을 수 없으면 빈 목록이다. */
    private List<String> requestOf(Long userId, Task task) {
        SortedMap<Long, String> texts = typed.originals(userId, task.requestMessageIds());
        return texts.size() == task.requestMessageIds().size() ? List.copyOf(texts.values()) : List.of();
    }


    /** 표시를 적거나 비운다. 적으려는데 이미 있으면 거짓이다. */
    private boolean mark(Long userId, Long checkId, boolean started) {
        return Boolean.TRUE.equals(transactions.execute(status -> {
            users.findByIdForUpdate(userId);
            ProactiveCheck locked = checks.findLockedById(checkId).orElseThrow(WatchResume::notFound);
            boolean marked = locked.resumeItems() != null && locked.resumeItems().item(MARK).filter(item -> item.resumedAt() != null).isPresent();
            if (started && marked) {
                return false;
            }
            Instant at = started ? clock.instant() : null;
            checks.recordResumeItems(checkId, ResumeItems.of(List.of(
                new ResumeItems.Item(MARK, List.of(), null, null, null, locked.finishedAt(), at, List.of()))));
            return true;
        }));
    }


    /** 그 메시지가 알린 확인 줄이다. 요청자의 지켜보기 확인만 찾는다. */
    private Optional<ProactiveCheck> checkOf(Long userId, ChatMessage message) {
        return news(message).flatMap(result -> checks.findByUserIdAndTriggerAndRootExecutionId(userId, CheckTrigger.WATCH, result.rootExecutionId()));
    }


    private Optional<Task> taskOf(Long userId, ChatMessage message) {
        return news(message).flatMap(result -> tasks.findByPublicIdAndOwnerUserIdAndKind(result.watch().taskId(), userId, TaskKind.WATCH));
    }


    /** 새 소식 메시지의 값이다. 사이트가 막아 멈춘 메시지에서는 이어서 할 것이 없다. */
    private static Optional<RoomResult> news(ChatMessage message) {
        return RoomResults.read(message.content())
            .filter(result -> RoomResult.WATCH.equals(result.kind()) && result.watch() != null && !result.watch().halted() && result.rootExecutionId() != null);
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist");
    }
}
