package com.bifos.assistant.orchestration.subtask.application.port;

import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.WorkPlan;
import java.util.Optional;

/** 하위 작업을 돌릴 때 그 줄에 저장한 계획을 읽는다. 계획을 다루는 쪽이 구현해, 하위 작업이 계획 카드를 모르게 한다. */
public interface SubtaskPlans {

    /** 그 줄의 계획이다. 계획 없이 만든 일이거나 읽지 못하면 비어 있다. */
    Optional<WorkPlan> read(DelegatedSubtask row);
}
