package com.bifos.assistant.connector.workloop.application;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.orchestration.subtask.application.Subtasks;
import com.bifos.assistant.orchestration.subtask.application.dto.StoppedSubtasks;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 사이트 변경을 수락했을 때 이전 로그인만 기다리던 하위 작업을 그만둔다. */
@Service
@RequiredArgsConstructor
public class WorkLoopSiteChanges {

    private final DelegatedSubtaskRepository subtasks;
    private final Subtasks workSubtasks;


    /**
     * 선택 카드에 저장한 대상만 다시 읽어 현재 일에서 그만둔다.
     * 다른 사용자나 이미 끝난 줄은 {@link Subtasks#stop}의 조건부 전이가 건너뛴다.
     */
    @Transactional
    public List<StoppedSubtasks> stop(ConnectorAction choice, Collection<Long> subtaskIds, Instant now) {
        Map<Long, List<Long>> byWork = new LinkedHashMap<>();
        for (Long id : subtaskIds) {
            DelegatedSubtask row = subtasks.findById(id).orElse(null);
            if (row != null && choice.userId().equals(row.userId())) {
                byWork.computeIfAbsent(row.workId(), ignored -> new ArrayList<>()).add(id);
            }
        }
        return byWork.entrySet().stream()
            .map(entry -> workSubtasks.stopLocked(choice.userId(), entry.getKey(), entry.getValue(), false, false, now))
            .toList();
    }
}
