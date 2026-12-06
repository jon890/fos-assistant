package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.connector.action.application.dto.ConnectorActionChanged;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.orchestration.application.SubtaskScheduler;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * 넘기기가 닫히거나 승인 줄이 바뀌면, 그 줄이 하위 작업 실행의 것일 때 그 하위 작업의 다시 실행을 청한다(docs/features/agent/multi-task-card/design.md
 * 의 「멈춤과 조용한 이어 가기」 의 부르는 곳 표).
 *
 * <p>「다 했어요」, 대화 안 로그인, 저장한 로그인으로 다시 로그인, 승인 끝, 주인의 {@code UNKNOWN} 확인이 모두 커밋 뒤 {@link ConnectorActionChanged}
 * 를 내므로 여기 한 곳에서 받는다. 멈춘 줄이 아니면 {@link SubtaskScheduler#requestResume} 이 버린다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ConnectorSubtaskResumeListener {

    private final ConnectorHandoffRepository actions;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final SubtaskScheduler scheduler;
    private final BackgroundTasks tasks;


    @EventListener
    public void onChanged(ConnectorActionChanged event) {
        try {
            actions.findByPublicId(event.actionId()).ifPresent(action -> {
                Long subtaskId = subtaskExecutions.findSubtaskId(action.originExecutionId());
                if (subtaskId != null) {
                    // 사건은 다른 트랜잭션이 커밋한 직후의 콜백에서도 온다. 그 자리의 끝난 트랜잭션에 참여하면 전이가 저장되지 않으므로 새 스레드에서 한다.
                    tasks.start("subtask-resume-" + subtaskId, () -> scheduler.requestResume(action.userId(), subtaskId));
                }
            });
        } catch (RuntimeException ex) {
            log.warn("바뀐 줄의 하위 작업을 다시 실행하도록 청하지 못했다 actionId={}", event.actionId(), ex);
        }
    }
}
