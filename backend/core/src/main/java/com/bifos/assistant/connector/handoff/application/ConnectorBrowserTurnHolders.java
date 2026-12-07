package com.bifos.assistant.connector.handoff.application;

import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 브라우저 차례 줄의 열쇠가 아직 브라우저를 쓰는지 하위 작업 상태, 실행, 로그인 넘기기로 답한다(docs/features/agent/multi-task-card/design.md 의
 * 「브라우저 차례(PR3)」).
 *
 * <p>하위 작업은 실행 중, 차례 대기, 브라우저 대기면 쓰는 중이다. 멈췄는데 로그인 넘기기가 열려 있으면 로그인 시간만큼 차례를 쥐고(스펙 DECISION8,
 * DECISION33), 질문이나 승인을 기다리면 놓는다. 하위 작업이 아닌 실행은 트리에서 하위 작업 밖의 실행이 돌면 쓰는 중이고, 끝났는데 그 트리의 로그인 넘기기가
 * 열려 있으면 쥔다. 서비스를 부르지 않고 저장소만 읽어 넘기기와 다시 실행 쪽 빈과 서로 기대지 않는다.
 */
@Component
@RequiredArgsConstructor
public class ConnectorBrowserTurnHolders implements BrowserTurnHolders {

    private final DelegatedSubtaskRepository subtasks;
    private final AgentExecutionRepository executions;
    private final ConnectorHandoffRepository handoffs;


    @Override
    @Transactional(readOnly = true)
    public HolderState state(Long userId, String key) {
        Optional<Long> subtaskId = BrowserTurnKeys.subtaskId(key);
        if (subtaskId.isPresent()) {
            return subtaskState(userId, subtaskId.get());
        }
        return BrowserTurnKeys.rootId(key).map(rootId -> turnState(userId, rootId)).orElse(HolderState.GONE);
    }


    private HolderState subtaskState(Long userId, Long subtaskId) {
        DelegatedSubtask row = subtasks.findById(subtaskId).filter(found -> Objects.equals(found.userId(), userId)).orElse(null);
        if (row == null) {
            return HolderState.GONE;
        }
        return switch (row.status()) {
            case WAITING, RUNNING, BROWSER_WAIT -> HolderState.ACTIVE;
            case PAUSED -> handoffs.existsOpenOfSubtask(subtaskId, HandoffNeed.LOGIN) ? HolderState.LOGIN : HolderState.GONE;
            // 시작하지 않은 계획 줄은 브라우저 차례를 쥐지 않는다(docs/features/agent/plan-preview/design.md 의 「계획 저장」)
            case SUCCEEDED, FAILED, SKIPPED, STOPPED, PLANNED, UNSTARTED -> HolderState.GONE;
        };
    }


    private HolderState turnState(Long userId, Long rootId) {
        if (executions.existsRunningInTree(userId, rootId)) {
            return HolderState.ACTIVE;
        }
        return handoffs.existsOpenInTree(rootId, HandoffNeed.LOGIN) ? HolderState.LOGIN : HolderState.GONE;
    }
}
