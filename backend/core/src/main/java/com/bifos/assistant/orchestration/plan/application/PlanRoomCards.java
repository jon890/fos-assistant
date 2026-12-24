package com.bifos.assistant.orchestration.plan.application;

import com.bifos.assistant.chat.nextturn.application.port.RoomCards;
import com.bifos.assistant.orchestration.plan.application.dto.WorkPlanView.State;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 시작을 기다리거나 로그인을 확인하는 계획 카드다. 시작하면 서버가 같은 대화에서 로그인 확인을 이어 간다. */
@Service
@RequiredArgsConstructor
public class PlanRoomCards implements RoomCards {

    private final WorkPlans plans;


    @Override
    public boolean anyOpen(Long userId, Long conversationId) {
        return plans.views(userId, conversationId).stream()
            .map(view -> view.plan().state())
            .anyMatch(state -> state == State.PLANNED || state == State.STARTING);
    }
}
