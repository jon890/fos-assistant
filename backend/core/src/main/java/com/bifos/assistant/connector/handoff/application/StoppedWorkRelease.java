package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffOutcome;
import com.bifos.assistant.connector.handoff.application.dto.StopReleaseResult;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.orchestration.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.application.dto.SubtaskStopResult;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.infra.SubtaskExecutionRepository;
import java.util.Objects;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * [이어 하기] 가 같은 일을 다시 시키기 전에 멈춘 넘기기를 놓는다(docs/features/proactive/resume-yesterday/design.md 의 「다시 시키기(PR2)」 2번).
 *
 * <p>맡긴 일 카드와 바로 부른 turn 의 넘기기는 이어 갈 수 없음({@code UNAVAILABLE})으로 닫는다. 하위 작업 실행의 넘기기는 닫지 않고 그 하위 작업을
 * 그만둔다. 닫으면 닫기 사건이 그 하위 작업을 다시 깨워 같은 일을 두 번 한다. 알림 줄은 남기지 않는다. 다시 시키는 글이 곧 대화에 보이기 때문이다. 이미 제출한
 * 결제의 인증을 놓을 때만 주문 내역을 확인하라는 글을 남긴다.
 */
@Service
@RequiredArgsConstructor
public class StoppedWorkRelease {

    private final ConnectorHandoffRepository actions;
    private final ConnectorHandoffs handoffs;
    private final SubtaskExecutionRepository subtaskExecutions;
    private final SubtaskScheduler subtasks;


    /**
     * 그 사용자의 넘기기 하나를 놓는다.
     *
     * @throws ApiException 줄이 없거나 남의 줄이거나 넘기기가 아니면 {@code CONVERSATION_NOT_FOUND}. 없는 번호와 같은 답이다
     */
    public StopReleaseResult release(CurrentUser user, UUID publicId) {
        ConnectorAction action = actions.findByPublicId(publicId)
            .filter(found -> Objects.equals(found.userId(), user.id()))
            .filter(found -> found.handoff() != null && found.handoff().need() != null)
            .orElseThrow(() -> new ApiException(ErrorCode.CONVERSATION_NOT_FOUND, "this conversation does not exist"));
        if (action.handoff().closedAt() != null) {
            return StopReleaseResult.ALREADY_CLOSED;
        }
        Long subtaskId = subtaskExecutions.findSubtaskId(action.originExecutionId());
        if (subtaskId == null) {
            return handoffs.abandon(action, false, HandoffOutcome.UNAVAILABLE) ? StopReleaseResult.CLOSED : StopReleaseResult.ALREADY_CLOSED;
        }
        if (subtasks.stopSubtask(user.id(), subtaskId, false) == SubtaskStopResult.APPROVED_RUNNING) {
            return StopReleaseResult.APPROVED_RUNNING;
        }
        // 이미 끝난 줄이라 그만두기가 정리하지 않았으면 남은 카드만 닫는다. 이어 갈 실행이 없으므로 탭도 놓는다(넘기기 카드의 「그만할래요」 와 같다)
        handoffs.abandon(action, true, HandoffOutcome.STOPPED);
        return StopReleaseResult.SUBTASK_STOPPED;
    }
}
