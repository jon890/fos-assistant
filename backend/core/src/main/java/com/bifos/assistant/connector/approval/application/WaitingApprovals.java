package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.connector.action.application.ConnectorActionDetails;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ApprovalItemLabel;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.approval.application.dto.WaitingApproval;
import com.bifos.assistant.connector.approval.infra.WaitingApprovalRepository;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.contentdraft.application.ContentDraftJobs;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 작업 보드의 대기와 진행 중 열이 읽는 판정 줄이다(docs/features/agent/work-tree/design.md 의 「작업이 되는 것과 열」, 「대기와 완료의 경계」).
 *
 * <p>사용자의 모든 대화에서 읽는다. 지운 대화와 카드에 묶인 줄을 빼는 일은 부르는 쪽이 한다. 끝난 줄은 {@link FinishedApprovals} 가 읽고, 두 입구는 같은 줄을
 * 함께 돌려주지 않는다. 넘기기가 열린 줄은 이쪽만이고, 결과 모름과 실행하지 못한 줄은 확인 전에는 이쪽, 확인한 뒤에는 그쪽이다.
 */
@Service
@RequiredArgsConstructor
public class WaitingApprovals {
    private static final Set<ActionStatus> OPEN = EnumSet.of(ActionStatus.PENDING, ActionStatus.EXECUTING, ActionStatus.WAITING);

    private final WaitingApprovalRepository actions;
    private final ConnectorCatalogCache catalog;
    private final ContentDraftJobs contentDrafts;


    /** 사람이 해야 하거나 실행 중인 그 사용자의 줄이다. 대화가 있는 줄만이다. 줄 번호 순이다. */
    @Transactional(readOnly = true)
    public List<WaitingApproval> of(Long userId) {
        return views(userId, actions.findWaitingOf(userId, OPEN, ActionStatus.UNKNOWN, ActionStatus.REJECTED,
            ConnectorAction.UNEXECUTED_CODES));
    }


    /** 그 사용자의 그 공개 번호 줄이다. 상태를 가리지 않는다. 맡긴 일 카드의 단계 목록이 줄 제목을 읽는다. 남의 번호는 빠진다. 줄 번호 순이다. */
    @Transactional(readOnly = true)
    public List<WaitingApproval> rows(Long userId, Collection<UUID> publicIds) {
        if (publicIds.isEmpty()) {
            return List.of();
        }
        return views(userId, actions.findByUserIdAndPublicIdIn(userId, publicIds).stream()
            .sorted(Comparator.comparing(ConnectorAction::id))
            .toList());
    }


    private List<WaitingApproval> views(Long userId, List<ConnectorAction> rows) {
        Set<Long> drafts = contentDrafts.linkedActionRows(userId, rows.stream().map(ConnectorAction::id).toList());
        Map<String, Optional<ConnectorManifest>> manifests = new HashMap<>();
        return rows.stream()
            .map(action -> {
                Optional<ConnectorManifest> manifest = manifests.computeIfAbsent(action.connectorId(),
                    id -> ConnectorActionDetails.readManifest(catalog, id));
                String pluginName = manifest.map(ConnectorManifest::title).filter(title -> !title.isBlank()).orElse(action.connectorId());
                ActionHandoff handoff = action.handoff();
                boolean approval = action.status() != null;
                return new WaitingApproval(action.id(), action.publicId(), action.originExecutionId(), action.conversationId(),
                    action.connectorId(), pluginName, action.toolName(), approval ? ConnectorActionDetails.title(action, manifest) : null,
                    action.risk(), action.status(), action.errorCode(), handoff == null ? null : handoff.need(),
                    handoff == null ? null : handoff.at(), handoff == null ? null : handoff.closedAt(), action.acknowledgedAt(),
                    action.createdAt(), action.decidedAt(), action.executedAt(), drafts.contains(action.id()),
                    approval ? ApprovalItemLabel.of(ConnectorActionDetails.view(action, manifest).argsJson()) : null);
            })
            .toList();
    }
}
