package com.bifos.assistant.connector.workloop.application;

import com.bifos.assistant.connector.handoff.application.dto.SiteChangeTarget;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import java.util.Collection;
import com.bifos.assistant.connector.action.application.dto.ConnectorActionChanged;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.shared.concurrent.BackgroundTasks;
import org.springframework.context.event.EventListener;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 같은 사이트의 새 로그인 카드가 기존 하위 작업의 기다림을 이어 받게 한다. */
@Service
@RequiredArgsConstructor
public class WorkLoopLoginWaits {

    private final DelegatedSubtaskRepository subtasks;
    private final ConnectorHandoffRepository handoffs;
    private final SubtaskScheduler scheduler;
    private final BackgroundTasks tasks;


    /** 커밋된 로그인 결과만 현재 시도에 연결된 줄로 전달한다. */
    @EventListener
    public void onChanged(ConnectorActionChanged event) {
        handoffs.findByPublicId(event.actionId()).filter(a -> a.handoff() != null && a.handoff().closedAt() != null)
            .filter(a -> HandoffOutcome.continues(a.handoff().outcome()) || a.handoff().outcome() == HandoffOutcome.STOPPED)
            .ifPresent(a -> tasks.start("login-waits", () -> subtasks.loginFollowers(a.userId(), a.publicId(), a.originExecutionId())
                .forEach(row -> {
                    if (HandoffOutcome.continues(a.handoff().outcome()) || handoffs.droppedWithOtherConversation(a.id(), row.id())) {
                        // 카드가 있던 다른 대화를 지워 닫혔으면 이 일을 그만둔 것이 아니다. 이어 가며 로그인을 다시 청한다
                        scheduler.requestResume(a.userId(), row.id());
                    } else {
                        scheduler.stopSubtask(a.userId(), row.id(), a.loginReplacementId() == null);
                    }
                })));
    }


    /**
     * 새 카드가 저장된 트랜잭션에서만 부른다. 예전 실행이나 다른 사용자의 줄은 조건부 갱신에서 제외한다.
     * 갱신하지 못한 대상은 새 카드로 억지로 이어 붙이지 않아 별개의 기다림으로 남긴다.
     */
    @Transactional
    public int move(Long userId, Collection<SiteChangeTarget> targets, UUID replacementHandoffId, Long replacementExecutionId) {
        int moved = 0;
        for (SiteChangeTarget target : targets) {
            moved += subtasks.moveLoginWait(target.subtaskId(), userId, target.executionId(), target.updatedAt(), target.handoffId(), replacementHandoffId,
                replacementExecutionId);
        }
        return moved;
    }
}
