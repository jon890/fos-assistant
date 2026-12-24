package com.bifos.assistant.orchestration.plan.application;

import com.bifos.assistant.chat.nextturn.application.port.RoomCards;
import com.bifos.assistant.orchestration.domain.WorkPlan;
import com.bifos.assistant.orchestration.infra.DelegatedSubtaskRepository;
import java.time.Clock;
import java.time.Instant;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 시작을 기다리거나 로그인을 확인하는 기한 안의 계획 카드다. 시작하면 서버가 같은 대화에서 로그인 확인을 이어 간다. */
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
