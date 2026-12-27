package com.bifos.assistant.orchestration.work.application;

import com.bifos.assistant.chat.delivery.application.ResultDeliveryReads;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated.Refusal;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 실패한 일을 비서가 다시 맡길 수 있는 횟수의 상한이다. 일반 맡기기와 계획 저장이 함께 쓴다. */
@Component
@RequiredArgsConstructor
class RedelegationLimit {

    private final DelegatedSubtaskRepository subtasks;
    private final ResultDeliveryReads deliveries;
    private final LiveProperties<DelegationProperties> properties;


    /**
     * 일반 맡기기와 계획 저장은 모두 사용자 잠금 안에서 같은 호출인지 확인하고 이 검사를 거친다. 결과 답을 연 일에서 처음 맡긴 실행까지 거슬러 올라간다. 그 계통에서 첫 실패를 받은 뒤 만든 일은 아직 돌고 있어도 다시 맡기기에 센다.
     * 사람의 새 메시지는 새 실행이라 처음부터 센다. 사람이 직접 맡겨 부모 실행이 없는 일도 결과 답의 실패 시각을 기준으로 센다.
     */
    Optional<WorkCreated> refusalOf(AgentExecution origin) {
        Set<Long> origins = new HashSet<>();
        Long executionId = origin.id();
        Instant failedAt = null;
        while (executionId != null && origins.add(executionId)) {
            Instant local = subtasks.firstFailureOfOrigin(executionId);
            if (local != null && (failedAt == null || local.isBefore(failedAt))) {
                failedAt = local;
            }
            List<DelegatedSubtask> parent = deliveries.workOfAttempt(executionId)
                .map(subtasks::findByWorkIdOrderBySeqAsc).orElse(List.of());
            executionId = parent.isEmpty() ? null : parent.getFirst().originExecutionId();
            if (executionId == null && parent.stream().anyMatch(row -> row.status() == SubtaskStatus.FAILED)) {
                failedAt = parent.getFirst().workFinishedAt();
            }
        }
        if (failedAt != null && subtasks.countWorksSince(origins, failedAt) >= properties.current().maxRedelegations()) {
            return Optional.of(WorkCreated.refused(Refusal.REDELEGATION_LIMIT, "실패한 일을 다시 맡길 수 있는 횟수를 다 썼다"));
        }
        return Optional.empty();
    }
}
