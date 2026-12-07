package com.bifos.assistant.connector.approval.application;

import com.bifos.assistant.connector.action.application.ConnectorActionDetails;
import com.bifos.assistant.connector.action.application.ConnectorApprovalRows;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ApprovalItemLabel;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.connector.approval.application.dto.FinishedApproval;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.connector.contentdraft.application.ContentDraftJobs;
import com.bifos.assistant.hermes.application.dto.ConnectorManifest;
import java.time.Instant;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 끝난 승인 줄을 읽는다. 완료한 일이 부른다(docs/features/chat/todo-screen/design.md 의 「줄이 되는 것과 되지 않는 것(PR1)」,
 * docs/features/agent/work-tree/design.md 의 「끝난 승인 줄의 자리」). 승인 카드를 띄운 실행의 계기는 가리지 않는다(todo-screen 스펙 DECISION24).
 *
 * <p>드는 줄은 사람이 승인해 실행이 끝난 줄, 사람이 거절했거나 기한이 지난 줄, 사람이 확인한 실행하지 못한 줄이다. 사람의 확인을 기다리는 줄(주인이 확인하지 않은
 * {@code UNKNOWN}, 넘기기가 열린 줄, 확인하지 않은 실행하지 못한 줄)과 새 카드가 닫은 줄({@code replaced}), 원고가 바뀐 줄({@code draft_stale})은
 * 들지 않는다. 그 줄들은 작업 보드의 대기 열에 있거나 어디에도 없다.
 */
@Service
@RequiredArgsConstructor
public class FinishedApprovals {
    private static final Set<ActionStatus> ENDED = Set.of(ActionStatus.SUCCEEDED, ActionStatus.FAILED, ActionStatus.UNKNOWN,
        ActionStatus.REJECTED, ActionStatus.EXPIRED);
    private static final Set<String> NOT_SHOWN = Set.of(ConnectorApprovalRows.REPLACED, ConnectorAction.DRAFT_STALE);

    private final ConnectorActionRepository actions;
    private final ConnectorCatalogCache catalog;
    private final ContentDraftJobs contentDrafts;


    /** 끝난 시각이 {@code [from, to)} 인 줄이다. 끝난 시각 순이다. */
    @Transactional(readOnly = true)
    public List<FinishedApproval> between(Long userId, Instant from, Instant to) {
        List<ConnectorAction> rows = actions.findDecidedEnded(userId, ENDED, from, to).stream()
            .filter(FinishedApprovals::shown)
            .filter(action -> {
                Instant ended = endedAt(action);
                return !ended.isBefore(from) && ended.isBefore(to);
            })
            .toList();
        Set<Long> drafts = contentDrafts.linkedActionRows(userId, rows.stream().map(ConnectorAction::id).toList());
        Map<String, Optional<ConnectorManifest>> manifests = new HashMap<>();
        return rows.stream()
            .map(action -> {
                Optional<ConnectorManifest> manifest = manifests.computeIfAbsent(action.connectorId(),
                    id -> ConnectorActionDetails.readManifest(catalog, id));
                String pluginName = manifest.map(ConnectorManifest::title).filter(title -> !title.isBlank()).orElse(action.connectorId());
                return new FinishedApproval(action.id(), action.publicId(), action.originExecutionId(), action.conversationId(),
                    action.connectorId(), pluginName, action.toolName(), ConnectorActionDetails.title(action, manifest), action.risk(),
                    action.status(), action.errorCode(), endedAt(action), drafts.contains(action.id()),
                    ApprovalItemLabel.of(ConnectorActionDetails.view(action, manifest).argsJson()));
            })
            .sorted(Comparator.comparing(FinishedApproval::endedAt).thenComparing(FinishedApproval::rowId))
            .toList();
    }


    /** 완료 열에 드는 줄인가. 대기 열에 있는 줄과 어디에도 보이지 않는 줄을 뺀다(work-tree 설계 「대기와 완료의 경계」). */
    private static boolean shown(ConnectorAction action) {
        ActionHandoff handoff = action.handoff();
        if (handoff != null && handoff.need() != null && handoff.closedAt() == null) {
            return false;
        }
        if (action.status() == ActionStatus.UNKNOWN) {
            return action.acknowledgedAt() != null;
        }
        if (action.status() != ActionStatus.REJECTED || action.errorCode() == null) {
            return true;
        }
        if (NOT_SHOWN.contains(action.errorCode())) {
            return false;
        }
        // 확인 시각이 결정 시각과 같은 줄은 마이그레이션이 확인 처리한 옛 줄이라 담지 않는다(work-tree 설계 「옛 결과 모름 승인과 옛 실행하지 못한 승인」)
        return !ConnectorAction.unexecuted(action.status(), action.errorCode())
            || action.acknowledgedAt() != null && action.acknowledgedAt().isAfter(action.decidedAt());
    }


    /** 실행 시각, 확인 시각, 넘기기를 닫은 시각, 결정 시각 가운데 가장 늦은 것이다. 결정 시각은 늘 있다. */
    static Instant endedAt(ConnectorAction action) {
        ActionHandoff handoff = action.handoff();
        return Stream.of(action.executedAt(), action.acknowledgedAt(), handoff == null ? null : handoff.closedAt(), action.decidedAt())
            .filter(Objects::nonNull)
            .max(Comparator.naturalOrder())
            .orElseThrow();
    }
}
