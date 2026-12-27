package com.bifos.assistant.followup.application;

import com.bifos.assistant.chat.conversation.application.ConversationPublicIdLookup;
import com.bifos.assistant.chat.conversation.application.PendingMessageStore;
import com.bifos.assistant.chat.conversation.domain.ChatMessage;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.domain.ResumeRef;
import com.bifos.assistant.chat.conversation.domain.type.MessageRole;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.chat.nextturn.application.PendingMessageService;
import com.bifos.assistant.chat.nextturn.application.dto.PendingAppend;
import com.bifos.assistant.chat.nextturn.application.dto.PendingResumeCancelled;
import com.bifos.assistant.chat.room.application.RoomConversations;
import com.bifos.assistant.chat.turn.application.TurnCancellation;
import com.bifos.assistant.feedback.application.DecisionFeedbackRecorder;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackEventType;
import com.bifos.assistant.followup.application.dto.FollowUpStart;
import com.bifos.assistant.followup.application.port.StartedWorkStates;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.domain.StartDetail;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.followup.infra.repository.FollowUpRepository;
import com.bifos.assistant.followup.infra.FollowUpStartDetails;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 할 일의 「지금 하기」 와 제안의 「지금 바로 진행하기」 다. 저장한 시작 글을 요청자의 기본 대화의 대기 줄에 새 사용자 메시지로
 * 넣는다(docs/features/connectors/card-statement/design.md 의 「할 일에서 시작하기」, 「두 번 누르기 막기」). 제안이면 같은 트랜잭션에서 받아들인다.
 *
 * <p>할 일 줄을 잠근 한 트랜잭션에서 글을 넣고 시작 표시를 적는다. 둘은 함께 남거나 함께 되돌아간다. 화면 알림과 보내기는 커밋한 뒤에 한다. 이 할 일을 예약 실행이
 * 만들었다는 사실은 새 실행으로 넘기지 않는다. 사람이 누른 보통 메시지라 바깥 서비스를 보기만 하는 실행이 아니다. 다만 제안의 시작 글은 비서가 바깥 글을 보고 쓴
 * 글일 수 있어, 보낸 메시지에 그 표시({@link ResumeRef#proposed})를 남겨 바깥 글 판정이 사용자가 직접 한 말로 보지 않게 한다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class FollowUpStarts {

    private final FollowUpRepository followUps;
    private final FollowUpStartDetails details;
    private final RoomConversations rooms;
    private final ConversationPublicIdLookup conversationIds;
    private final PendingMessageService pending;
    private final PendingMessageStore pendingRows;
    private final ChatMessageRepository messages;
    private final AgentExecutionRepository executions;
    private final TurnCancellation turns;
    private final StartedWorkStates startedWorks;
    private final TransactionTemplate transactions;
    private final DecisionFeedbackRecorder feedback;
    private final Clock clock;


    /**
     * 시작 글을 보낸다. 앞서 넣은 글이 대기 중이거나 그 글로 시작한 일이 끝나지 않았으면 새로 넣지 않는다.
     *
     * @param proposal 화면이 제안 카드로 보이던 것을 눌렀는가. 다른 기기에 남은 제안 카드로 이미 받아들여 끝난 일을 다시 시작하지 않게 한다
     * @throws ApiException 요청자의 할 일이 아니면 {@code FOLLOW_UP_NOT_FOUND}, 챙기는 할 일이나 만료되지 않은 제안이 아니거나 누른 화면과 상태가 다르거나 시작 글이 없으면 {@code FOLLOW_UP_STATE_CONFLICT},
     * 대기 줄이 가득 찼으면 {@code PENDING_QUEUE_FULL}
     */
    public FollowUpStart start(CurrentUser user, UUID id, boolean proposal) {
        if (followUps.findByPublicIdAndUserId(id, user.id()).isEmpty()) {
            throw notFound();
        }
        // 기본 대화가 없으면 따로 커밋해 만든다. 할 일 줄을 잠근 채 만들지 않는다
        Conversation room = rooms.findOrCreate(user);
        Pressed pressed = transactions.execute(status -> press(user, id, room, proposal));
        if (pressed.appended() != null) {
            pending.afterResumeAppended(pressed.appended());
        }
        log.info("follow-up start userId={} followUpId={} started={}", user.id(), id, pressed.appended() != null);
        return new FollowUpStart(pressed.appended() != null, pressed.conversationId());
    }


    /** 할 일 줄을 잠그고 표시를 확인한 뒤 글과 표시를 함께 남긴다. 제안이면 함께 받아들인다. 트랜잭션 안에서 부른다(rule-68). */
    private Pressed press(CurrentUser user, UUID id, Conversation room, boolean proposal) {
        FollowUp row = followUps.findByPublicIdAndUserIdForUpdate(id, user.id()).orElseThrow(FollowUpStarts::notFound);
        StartDetail detail = details.read(row).orElse(null);
        Instant now = clock.instant();
        if (!row.status().open() || row.expiredAt(now) || detail == null) {
            throw conflict();
        }
        Optional<UUID> running = running(user, row, detail);
        if (running.isPresent()) {
            return new Pressed(null, running.get());
        }
        // 앞에서 같은 제안의 일이 돌고 있으면 그 대화로 보냈다. 여기서는 이미 받아들인 제안으로 새 일을 시작하지 않는다
        if (proposal != (row.status() == FollowUpStatus.PROPOSED)) {
            throw conflict();
        }
        long last = messages.findFirstByConversationIdOrderByIdDesc(room.id()).map(ChatMessage::id).orElse(0L);
        PendingAppend appended = pending.appendResume(user, room.id(), detail.startText(),
            detail.proposal() == null ? ResumeRef.followUp(row.publicId()) : ResumeRef.proposal(row.publicId()));
        if (row.status() == FollowUpStatus.PROPOSED) {
            row.accept(now);
            feedback.record(FollowUpService.feedbackOf(row, FeedbackEventType.ACCEPTED, FeedbackActor.USER, now).reason("STARTED"));
        }
        details.write(row, detail.startedAt(new StartDetail.Started(room.id(), last)));
        return new Pressed(appended, room.publicId());
    }


    /** 대기 말풍선을 취소하면 시작 표시를 지워 다시 누를 수 있게 한다. 취소 API 가 실패하지 않게 예외는 로그만 남긴다. */
    @EventListener
    public void onCancelled(PendingResumeCancelled event) {
        if (event.resume().followUp() == null) {
            return;
        }
        try {
            UUID id = UUID.fromString(event.resume().followUp());
            transactions.executeWithoutResult(status -> followUps.findByPublicIdAndUserIdForUpdate(id, event.userId())
                .ifPresent(row -> details.read(row)
                    // 취소한 뒤 이 사건이 오기 전에 다시 눌렀으면 새 표시를 지우지 않는다
                    .filter(detail -> detail.started() != null && !waiting(row, detail.started())
                        && sent(row, detail.started()).isEmpty())
                    .ifPresent(detail -> details.write(row, detail.notStarted()))));
        } catch (RuntimeException ex) {
            log.warn("취소한 시작 글의 표시를 비우지 못했다 userId={} kind={}", event.userId(), ex.getClass().getSimpleName());
        }
    }


    /**
     * 앞서 시작한 일이 끝나지 않았으면 그 대화의 공개 식별자다. 대화를 지웠거나 대기 글과 보낸 메시지가 모두 없거나 그 일이 끝났으면 비어 있다.
     *
     * <p>대기 줄에서 빼는 것과 메시지로 남기는 것은 한 트랜잭션이다. 대기 줄을 먼저 읽으면 그 사이의 글을 놓치지 않는다.
     */
    private Optional<UUID> running(CurrentUser user, FollowUp row, StartDetail detail) {
        StartDetail.Started started = detail.started();
        if (started == null) {
            return Optional.empty();
        }
        Long conversationId = started.conversationId();
        UUID conversation = conversationIds.activePublicIdsOf(Set.of(conversationId)).get(conversationId);
        if (conversation == null) {
            return Optional.empty();
        }
        return waiting(row, started) || sentAndRunning(user, row, started) ? Optional.of(conversation) : Optional.empty();
    }


    private boolean waiting(FollowUp row, StartDetail.Started started) {
        return pendingRows.read(started.conversationId()).items().stream()
            .anyMatch(item -> item.resume() != null && item.resume().startedFrom(row.publicId()));
    }


    /** 그 시작이 남긴 사용자 메시지다. 보내지 않았거나 대화를 정리했으면 비어 있다. */
    private Optional<ChatMessage> sent(FollowUp row, StartDetail.Started started) {
        return messages.findByConversationIdAndIdGreaterThanAndRoleAndSentPartsIsNotNullOrderByIdDesc(
            started.conversationId(), started.afterMessageId(), MessageRole.USER).stream()
            .filter(message -> message.sentParts() != null
                && message.sentParts().resumes().stream().anyMatch(ref -> ref.startedFrom(row.publicId())))
            .findFirst();
    }


    /** 보낸 글의 실행이 돌거나, 답을 마쳤어도 그 시작에서 나온 사람 차례의 카드나 맡긴 하위 일이 남았는가. */
    private boolean sentAndRunning(CurrentUser user, FollowUp row, StartDetail.Started started) {
        Long conversationId = started.conversationId();
        Optional<ChatMessage> sent = sent(row, started);
        if (sent.isEmpty()) {
            return false;
        }
        List<AgentExecution> runs = executions.findByConversationIdAndQuestionMessageId(conversationId, sent.get().id());
        if (runs.isEmpty()) {
            // 메시지를 남긴 뒤 실행 줄을 만들기 전이면 turn 잠금으로 안다. 잠금도 없으면 실행을 만들지 못하고 끝났다
            return turns.findByConversation(conversationId).isPresent();
        }
        return runs.stream().anyMatch(run -> run.status() == ExecutionStatus.RUNNING)
            || startedWorks.unfinished(user, conversationId, sent.get().id(), runs.stream().map(AgentExecution::treeRootId).toList());
    }


    private static ApiException conflict() {
        return new ApiException(ErrorCode.FOLLOW_UP_STATE_CONFLICT, "this follow-up cannot be started");
    }


    private static ApiException notFound() {
        return new ApiException(ErrorCode.FOLLOW_UP_NOT_FOUND, "no such follow-up");
    }


    /**
     * 한 번 누른 결과다.
     *
     * @param appended 새로 넣은 글. 이미 시작했으면 null
     */
    private record Pressed(PendingAppend appended, UUID conversationId) {
    }
}
