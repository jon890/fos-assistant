package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.connector.action.application.ConnectorActionDetails;
import com.bifos.assistant.connector.action.domain.ApprovalItemLabel;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.dto.FinishedApproval;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.contentdraft.application.ContentDraftJobs;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 사람이 승인을 눌러 실행이 끝난 승인 줄을 읽는다. 완료한 일이 부른다(docs/features/chat/todo-screen/design.md 의 「줄이 되는 것과 되지 않는 것(PR1)」).
 * 거절, 만료, 아직 실행 중인 줄은 들지 않는다. 승인 카드를 띄운 실행의 계기는 가리지 않는다(todo-screen 스펙 DECISION24).
 */
@Service
@RequiredArgsConstructor
public class FinishedApprovals {
    private static final Set<ActionStatus> EXECUTED = Set.of(ActionStatus.SUCCEEDED, ActionStatus.FAILED, ActionStatus.UNKNOWN);

    /** 실행 시각 색인이 없어 만든 시각으로 넓게 읽는 폭이다. 승인 카드가 뜬 뒤 이보다 오래 지나 실행된 줄은 빠진다. */
    static final Duration CREATED_WINDOW = Duration.ofDays(7);

    private final ConnectorActionRepository actions;
    private final ConnectorCatalogCache catalog;
    private final ContentDraftJobs contentDrafts;


    /** 실행이 {@code from} 이상에 끝난 줄이다. 실행 시각 순이다. */
    @Transactional(readOnly = true)
    public List<FinishedApproval> since(Long userId, Instant from) {
        List<ConnectorAction> rows = actions.findDecidedExecuted(userId, EXECUTED, from.minus(CREATED_WINDOW), from);
        Set<Long> drafts = contentDrafts.linkedActionRows(userId, rows.stream().map(ConnectorAction::id).toList());
        Map<String, Optional<ConnectorManifest>> manifests = new HashMap<>();
        return rows.stream()
            .map(action -> {
                Optional<ConnectorManifest> manifest = manifests.computeIfAbsent(action.connectorId(),
                    id -> ConnectorActionDetails.readManifest(catalog, id));
                String pluginName = manifest.map(ConnectorManifest::title).filter(title -> !title.isBlank()).orElse(action.connectorId());
                return new FinishedApproval(action.publicId(), action.originExecutionId(), action.conversationId(), action.connectorId(),
                    pluginName, action.toolName(), ConnectorActionDetails.title(action, manifest), action.risk(), action.status(),
                    action.executedAt(), drafts.contains(action.id()),
                    ApprovalItemLabel.of(ConnectorActionDetails.view(action, manifest).argsJson()));
            })
            .toList();
    }
}
