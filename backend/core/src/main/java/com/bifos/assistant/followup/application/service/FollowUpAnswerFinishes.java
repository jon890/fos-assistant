package com.bifos.assistant.followup.application.service;

import com.bifos.assistant.chat.turn.application.DeliveredStarts;
import com.bifos.assistant.chat.turn.application.dto.AnswerSaved;
import com.bifos.assistant.followup.application.FollowUpChatStarts;
import com.bifos.assistant.followup.application.FollowUpService;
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
    public boolean request(Long userId, Long executionId, UUID id) {
        AgentExecution run = executions.lockById(executionId)
            .filter(row -> row.status() == ExecutionStatus.RUNNING && userId.equals(row.userId()) && row.parentExecutionId() == null && row.conversationId() != null)
            .orElse(null);
        if (run == null) {
            return false;
        }
        FollowUp row = open(userId, id).orElse(null);
        if (row == null) {
            return false;
        }
        Optional<String> start = startKey(row, run.conversationId());
        if (start.isEmpty() || !belongsToStart(run, row)) {
            return false;
        }
        String key = start.get();
        if (!requests(executionId).contains(key)) {
            events.save(ExecutionEvent.builder().executionId(executionId).sequence(events.firstNegativeSequence(executionId) - 1)
                .eventType(ExecutionEventType.FOLLOW_UP_FINISH).detail(key).occurredAt(clock.instant()).build());
        }
        return true;
    }


    /** 단추로 보낸 글은 시작 표시 뒤에 있다. 대화에서 내린 제안은 그 제안을 내린 실행의 질문에서 시작한다. */
    private boolean belongsToStart(AgentExecution run, FollowUp row) {
        Optional<Long> origin = delivered.startOf(run.userId(), run.conversationId(), run.id(), row.publicId().toString());
        // 일반 후속 질문은 시작 글로 이어지는 기록이 없다. 같은 대화의 시작 뒤에 보낸 질문만 받는다.
        Optional<Long> message = origin.or(() -> questions.messageIdOf(run.id()));
        Optional<StartDetail.Started> pressed = details.read(row).map(StartDetail::started);
        if (pressed.isPresent()) {
            return message.filter(id -> id > pressed.get().afterMessageId()).isPresent();
        }
        // 한 답에서 앞 단추의 일과 새로 내린 제안을 함께 맡기면 대표 메시지는 앞 단추의 글이다.
        // 대화에서 내린 제안은 시작을 거슬러 갈 때 되돌리지 않은 실행만 포함한다.
        return origin.isPresent() || chatStarts.startExecution(row.userId(), run.conversationId(), row.publicId())
            .flatMap(questions::messageIdOf)
            .filter(first -> message.filter(id -> id >= first).isPresent()).isPresent();
    }


    /** 답과 같은 트랜잭션에서 닫아 저장 실패도 함께 되돌린다. 여러 항목은 같은 순서로 잠근다. */
    @EventListener
    @Transactional(propagation = Propagation.MANDATORY)
    public void saved(AnswerSaved answer) {
        for (String key : requests(answer.executionId())) {
            UUID id = UUID.fromString(key.substring(0, key.indexOf(':')));
            open(answer.userId(), id)
                .filter(row -> startKey(row, answer.conversationId()).filter(key::equals).isPresent())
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


    /** 대화는 실행이 정한다. 제목이나 보낸 글은 사건에 남기지 않는다. */
    private Optional<String> startKey(FollowUp row, Long conversationId) {
        Optional<StartDetail.Started> pressed = details.read(row).map(StartDetail::started);
        if (pressed.isPresent()) {
            return pressed.filter(start -> conversationId.equals(start.conversationId())).map(start -> row.publicId() + ":button:" + start.afterMessageId());
        }
        return chatStarts.startExecution(row.userId(), conversationId, row.publicId()).map(run -> row.publicId() + ":chat:" + run);
    }
}
