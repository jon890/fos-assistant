package com.bifos.assistant.connector.browserlock.application;

import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.port.BrowserTurnHolders;
import com.bifos.assistant.browser.lock.application.BrowserQueuedApprovals;
import com.bifos.assistant.browser.lock.application.dto.HumanCharge;
import com.bifos.assistant.connector.action.application.CardBrowserKeys;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.handoff.infra.ConnectorHandoffRepository;
import com.bifos.assistant.connector.offer.application.SubtaskOfferWaits;
import com.bifos.assistant.orchestration.domain.BrowserTurnKeys;
import com.bifos.assistant.orchestration.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.infra.DelegatedSubtaskRepository;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.DelegatedAskRepository;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * 브라우저 자리를 쓰는 일이 아직 살아 있는지 하위 작업 상태, 실행, 사람을 기다리는 카드로 답한다(docs/features/browser/browser-per-subtask/design.md 의
 * 「배정과 대기」).
 *
 * <p>하위 작업은 실행 중, 차례 대기, 브라우저 대기면 일하는 중이고 멈췄으면 답을 기다리는 중이다. 대화의 답은 그 트리나 그 브라우저를 이어 쓰는 트리에서 하위
 * 작업 밖의 실행이 돌면 일하는 중이고, 모두 끝났으면 {@link BrowserWorkWaits} 가 기다림을 답한다. 서비스를 부르지 않고 저장소만 읽어 넘기기와 다시 실행 쪽 빈과
 * 서로 기대지 않는다.
 */
@Component
@RequiredArgsConstructor
public class ConnectorBrowserTurnHolders implements BrowserTurnHolders {

    private final DelegatedSubtaskRepository subtasks;
    private final AgentExecutionRepository executions;
    private final BrowserWorkWaits waits;


    @Override
    @Transactional(readOnly = true)
    public HolderState state(BrowserKey browserKey, HumanCharge charge) {
        HolderState own = BrowserTurnKeys.subtaskId(browserKey.work()).map(id -> subtaskState(browserKey.userId(), id)).orElse(HolderState.GONE);
        if (own != HolderState.GONE) {
            return own;
        }
        if (waits.roots(browserKey).stream().anyMatch(root -> executions.existsRunningInTree(browserKey.userId(), root))) {
            return HolderState.ACTIVE;
        }
        return waits.waiting(browserKey, charge.startedAt()) ? HolderState.WAITING : HolderState.GONE;
    }


    private HolderState subtaskState(Long userId, Long subtaskId) {
        DelegatedSubtask row = subtasks.findById(subtaskId).filter(found -> Objects.equals(found.userId(), userId)).orElse(null);
        if (row == null) {
            return HolderState.GONE;
        }
        return switch (row.status()) {
            case WAITING, RUNNING, BROWSER_WAIT -> HolderState.ACTIVE;
            case PAUSED -> HolderState.WAITING;
            // 시작하지 않은 계획 줄은 브라우저를 쓰지 않는다(docs/features/agent/plan-preview/design.md 의 「계획 저장」)
            case SUCCEEDED, FAILED, SKIPPED, LOGIN_EXPIRED, STOPPED, PLANNED, UNSTARTED -> HolderState.GONE;
        };
    }
}
