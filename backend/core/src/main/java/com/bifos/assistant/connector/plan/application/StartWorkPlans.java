package com.bifos.assistant.connector.plan.application;

import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.orchestration.plan.application.WorkPlanStarts;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.time.Instant;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/** 시작 API 와 평가 실행기가 함께 쓰는 계획 카드 서비스다. */
@Service
@RequiredArgsConstructor
public class StartWorkPlans {

    private final WorkPlanStarts plans;
    private final DelegatedTaskCards cards;


    /** 계획을 바로 대기열에 넣고 카드를 돌려준다. 로그인이 필요한 하위 작업만 자기 카드에서 기다리고 나머지는 먼저 진행한다. */
    public TaskCardView start(CurrentUser user, Long conversationId, Long workId, Instant plannedAt, Map<String, String> choices) {
        plans.request(user, conversationId, workId, plannedAt, choices);
        return card(user, conversationId, workId)
            .orElseThrow(() -> new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "일을 찾을 수 없습니다."));
    }


    public Optional<TaskCardView> card(CurrentUser user, Long conversationId, Long workId) {
        return cards.work(user, conversationId, workId);
    }
}
