package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.chat.conversation.application.CardPlaceMessages;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionDenyReason;
import com.bifos.assistant.connector.action.infra.ConnectorActionCounts;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 승인 줄이 어느 실행 트리에서 나왔는지 읽는다. 카드를 그릴 답은 {@link CardPlaceMessages} 가 정한다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class ConnectorActionRoots {

    private final ConnectorActionRepository actions;
    private final CardPlaceMessages places;
    private final ConnectorActionCounts counts;


    /**
     * 그 대화의 승인 줄마다 그 줄을 띄운 실행 트리의 루트 번호다.
     *
     * @param conversationId 주인인 것을 이미 확인한 대화의 번호
     */
    public Map<UUID, Long> ofActions(CurrentUser user, Long conversationId, Collection<UUID> actionIds) {
        if (actionIds.isEmpty()) {
            return Map.of();
        }
        List<ConnectorAction> found = actions.findByConversationIdAndUserIdAndPublicIdIn(conversationId, user.id(), actionIds);
        Map<Long, Long> roots = places.answersOf(found, ConnectorAction::originExecutionId);
        return found.stream()
            .filter(action -> roots.containsKey(action.originExecutionId()))
            .collect(Collectors.toMap(ConnectorAction::publicId, action -> roots.get(action.originExecutionId())));
    }


    /**
     * 그 실행들이 띄운 승인 줄 수다. 상태가 있는 줄만 승인 줄이고, Control Plane 동작({@code fos-assistant})의 승인 줄도 센다. 평가 시나리오가 아침 브리핑
     * 트리의 쓰기 0건을 판정할 때 쓴다(docs/features/admin/scenario-checks/design.md 의 "아침 브리핑의 쓰기 0건").
     */
    public long approvalRows(Collection<Long> executionIds) {
        return executionIds.isEmpty() ? 0 : counts.countByOriginExecutionIdInAndStatusIsNotNull(executionIds);
    }


    /** 그 실행들의 호출 가운데 먼저 살펴보기의 읽기 전용 실행이라 거절한 수다. 판정에 쓰지 않고 관측으로만 남긴다. */
    public long readOnlyDenials(Collection<Long> executionIds) {
        return executionIds.isEmpty() ? 0 : counts.countByOriginExecutionIdInAndDenyReason(executionIds, ActionDenyReason.READ_ONLY_RUN);
    }
}
