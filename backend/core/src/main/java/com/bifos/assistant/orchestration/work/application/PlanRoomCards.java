package com.bifos.assistant.orchestration.work.application;

import com.bifos.assistant.chat.nextturn.application.port.RoomCards;
import com.bifos.assistant.orchestration.subtask.domain.WorkPlan;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 조건의 답이나 다시 시작하기를 기다리는 기한 안의 계획 카드다. */
@Service
@RequiredArgsConstructor
public class PlanRoomCards implements RoomCards {

    private final DelegatedSubtaskRepository subtasks;
    private final Clock clock;


    @Override
    public boolean anyOpen(Long userId, Long conversationId, Instant since) {
        return subtasks.existsOpenPlan(userId, conversationId, since, clock.instant().minus(WorkPlan.TTL));
    }
}
