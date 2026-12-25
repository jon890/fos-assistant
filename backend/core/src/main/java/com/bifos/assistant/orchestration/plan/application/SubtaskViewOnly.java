package com.bifos.assistant.orchestration.plan.application;

import com.bifos.assistant.orchestration.application.DelegatedAsks;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.domain.WorkPlan;
import com.bifos.assistant.usage.tree.application.UnattendedOrigins;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 하위 작업의 다음 실행이 바깥 서비스를 보기만 하는지 정한다. 보기만 하는 실행에서 나온 일도 사람이 카드에서 고른 뒤에는 고른 일을 그대로 한다
 * (docs/features/agent/open-agent-tools/design.md 의 「제안만 하는 실행」).
 */
@Component
@RequiredArgsConstructor
public class SubtaskViewOnly {

    private final UnattendedOrigins origins;
    private final DelegatedAsks asks;
    private final WorkPlans plans;


    /** 보기만 하는 실행이 고치거나 대신 답한 줄은 그 앞에 사람이 골랐어도 보기만 한다. */
    public boolean of(DelegatedSubtask row) {
        return row.viewOnlyEdit() || row.viewOnly(origins::viewOnly) && !chosenByHuman(row);
    }


    /** 사람이 계획 카드에서 시작했거나 이 줄의 질문에 답했다. 서버가 자동으로 시작한 계획은 고른 것이 아니다. */
    private boolean chosenByHuman(DelegatedSubtask row) {
        return asks.answered(row)
            || row.plannedAt() != null && plans.read(row).map(WorkPlan::startedByHuman).filter(Boolean.TRUE::equals).isPresent();
    }
}
