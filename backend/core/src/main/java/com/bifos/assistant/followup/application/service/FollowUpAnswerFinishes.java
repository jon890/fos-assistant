package com.bifos.assistant.followup.application.service;

import com.bifos.assistant.chat.turn.application.DeliveredStarts;
import com.bifos.assistant.chat.turn.application.dto.AnswerSaved;
import com.bifos.assistant.followup.application.FollowUpChatStarts;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.followup.application.dto.FollowUpFinish;
import com.bifos.assistant.followup.domain.FollowUp;
import com.bifos.assistant.followup.domain.StartDetail;
import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import com.bifos.assistant.followup.infra.FollowUpStartDetails;
import com.bifos.assistant.followup.infra.repository.FollowUpRepository;
import com.bifos.assistant.usage.execution.application.ExecutionQuestions;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 비서가 맡은 일반 할 일만 답과 함께 끝낸다. 실패하거나 취소한 실행의 요청은 다른 답이 가져가지 않는다. */
@Service
@RequiredArgsConstructor
public class FollowUpAnswerFinishes {
    private final AgentExecutionRepository executions;
    private final ExecutionEventRepository events;
    private final FollowUpRepository followUps;
    private final FollowUpStartDetails details;
    private final FollowUpChatStarts chatStarts;
    private final FollowUpService service;
    private final DeliveredStarts delivered;
    private final ExecutionQuestions questions;
    private final Clock clock;


    /** 답 저장과 같은 순서로 실행과 할 일을 잠근다. 이미 끝난 실행이나 이전 시작에서 온 결과는 받지 않는다. */
    @Transactional
    public FollowUpFinish.Status request(Long userId, Long executionId, UUID id, FollowUpFinish.Source source) {
        AgentExecution run = executions.lockById(executionId)
            .filter(row -> row.status() == ExecutionStatus.RUNNING && userId.equals(row.userId()) && row.parentExecutionId() == null && row.conversationId() != null)
            .orElse(null);
        if (run == null) {
            return FollowUpFinish.Status.NOT_FOUND;
        }
        FollowUp row = open(userId, id).orElse(null);
        if (row == null) {
            return FollowUpFinish.Status.NOT_FOUND;
        }
        Start start = currentStart(row).orElse(null);
        if (start == null) {
            // 다른 대화에서도 비서에게 맡기지 않은 일만 즉시 끝낸다.
            if (source != FollowUpFinish.Source.DIRECT) {
                return FollowUpFinish.Status.NOT_FOUND;
            }
            service.finishLocked(row);
            return FollowUpFinish.Status.DONE;
        }
        if (!belongsToStart(run, row, start)) {
            return start.revised() ? FollowUpFinish.Status.CONFIRMATION_REQUIRED : FollowUpFinish.Status.NOT_FOUND;
        }
        String key = start.key(id);
        if (!requests(executionId).contains(key)) {
            events.save(ExecutionEvent.builder().executionId(executionId).sequence(events.firstNegativeSequence(executionId) - 1)
                .eventType(ExecutionEventType.FOLLOW_UP_FINISH).detail(key).occurredAt(clock.instant()).build());
        }
        return FollowUpFinish.Status.REQUESTED;
    }


    /** 단추로 보낸 글은 시작 표시 뒤에 있다. 대화에서 내린 제안은 그 제안을 내린 실행의 질문에서 시작한다. */
    private boolean belongsToStart(AgentExecution run, FollowUp row, Start start) {
        if (!run.conversationId().equals(start.conversationId())) {
            return false;
        }
        Optional<Long> origin = delivered.startOf(run.userId(), run.conversationId(), run.id(), row.publicId().toString());
        // 고친 시작은 이어진 글의 근거가 있어야 한다. 그냥 뒤에 보낸 질문을 시작 글로 보지 않는다.
        Optional<Long> message = start.revised() ? origin : origin.or(() -> questions.messageIdOf(run.id()));
        if (start.button()) {
            return message.filter(id -> id > start.number()).isPresent();
        }
        // 한 답에서 앞 단추의 일과 새로 내린 제안을 함께 맡기면 대표 메시지는 앞 단추의 글이다.
        // 대화에서 내린 제안은 시작을 거슬러 갈 때 되돌리지 않은 실행만 포함한다.
        return origin.isPresent() || questions.messageIdOf(start.number())
            .filter(first -> message.filter(id -> id >= first).isPresent()).isPresent();
    }


    /** 수정한 단추의 같은 시작 글이나 그 글에서 맡겨 온 결과인가. 확인 카드 판정에서도 같은 근거를 쓴다. */
    public boolean continuesRevisedStart(Long userId, Long conversationId, Long executionId, UUID id, StartDetail.Started started) {
        return conversationId.equals(started.conversationId())
            && delivered.startOf(userId, conversationId, executionId, id.toString()).filter(message -> message > started.afterMessageId()).isPresent();
    }


    /** 답과 같은 트랜잭션에서 닫아 저장 실패도 함께 되돌린다. 여러 항목은 같은 순서로 잠근다. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void saved(AnswerSaved answer) {
        for (String key : requests(answer.executionId())) {
            UUID id = UUID.fromString(key.substring(0, key.indexOf(':')));
            open(answer.userId(), id)
                .filter(row -> currentStart(row)
                    .filter(start -> answer.conversationId().equals(start.conversationId()) && key.equals(start.key(id)))
                    .filter(start -> start.button() || !chatStarts.undoneNow(answer.userId(), id, start.number())).isPresent())
                .ifPresent(service::finishLocked);
        }
    }


    private List<String> requests(Long executionId) {
        return events.findByExecutionIdInAndEventTypeOrderByExecutionIdAscSequenceAsc(List.of(executionId), ExecutionEventType.FOLLOW_UP_FINISH)
            .stream().map(ExecutionEvent::detail).filter(key -> key != null).distinct().sorted().toList();
    }


    private Optional<FollowUp> open(Long userId, UUID id) {
        return followUps.findByPublicIdAndUserIdForUpdate(id, userId)
            .filter(row -> row.paymentActionId() == null && row.status() == FollowUpStatus.OPEN && !row.expiredAt(clock.instant()));
    }


    /** 마지막 시작이다. 수정한 단추도 시작 자리이므로 즉시 완료하거나 더 옛 대화 시작으로 돌아가지 않는다. */
    private Optional<Start> currentStart(FollowUp row) {
        Optional<StartDetail.Started> button = details.read(row).map(StartDetail::started);
        if (button.isPresent()) {
            return button.map(kept -> new Start(kept.conversationId(), true, kept.afterMessageId(), kept.requiresCompletionConfirmation(), kept.revisionNumber()));
        }
        return chatStarts.startExecution(row.userId(), row.publicId()).map(id -> {
            Long conversationId = executions.findById(id).filter(run -> row.userId().equals(run.userId()))
                .map(AgentExecution::conversationId).orElse(null);
            return new Start(conversationId, false, id, false, 0);
        });
    }


    /** 버튼이면 누르기 직전 메시지 번호, 대화에서 시작했으면 제안을 내린 실행 번호다. */
    private record Start(Long conversationId, boolean button, long number, boolean revised, long revision) {
        String key(UUID id) {
            // 고치기 전에 받은 완료 요청이 뒤늦게 저장된 답으로 할 일을 닫지 않게 나눈다.
            String kind = revised ? ":revised-button:" : button ? ":button:" : ":chat:";
            return id + kind + number + (revised ? ":" + revision : "");
        }
    }
}
