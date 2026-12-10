package com.bifos.assistant.worktree.presentation;

import com.bifos.assistant.connector.approval.presentation.ConnectorActionDtos;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.web.OpensRun;
import com.bifos.assistant.worktree.application.ApprovalRetries;
import com.bifos.assistant.worktree.application.WorkTreeService;
import com.bifos.assistant.worktree.application.dto.ApprovalRetryResult;
import com.bifos.assistant.worktree.application.dto.WorkTreeView;
import com.bifos.assistant.worktree.presentation.WorkTreeDtos.ApprovalRetryRequest;
import com.bifos.assistant.worktree.presentation.WorkTreeDtos.ApprovalRetryView;
import jakarta.validation.Valid;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 작업 보드의 대기와 진행 중 열 경로다. 계약은 docs/features/agent/work-tree/design.md 의 「조회 API(PR1)」 가 갖는다. 주인은 웹 토큰의 사용자이고 인자가
 * 없다. 관리자 경로와 그룹 경로를 두지 않는다(스펙 DECISION12).
 *
 * <p>실행하지 못한 승인의 「다시 시도」 도 여기 둔다. 작업 트리와 승인 줄, 대기 줄을 함께 쓰므로 그 셋 가운데 가장 위인 작업 트리가 갖는다
 * (docs/features/admin/eval-screen-actions/design.md 의 「다시 시도」, DECISION3).
 */
@RestController
@RequestMapping("/api/v1/work-tree")
@RequiredArgsConstructor
public class WorkTreeController {
    private final WorkTreeService workTree;
    private final ApprovalRetries retries;
    private final CurrentUserProvider currentUser;


    @GetMapping
    public WorkTreeView list() {
        return workTree.of(currentUser.require());
    }


    /** 실행하지 못한 승인 한 줄을 다시 시도한다. 다시 시도 글을 그 대화의 대기 줄에 더하고 그 줄을 확인한다. */
    @OpensRun
    @PostMapping("/approvals/{actionId}/retry")
    public ApprovalRetryView retry(@PathVariable UUID actionId, @Valid @RequestBody ApprovalRetryRequest request) {
        ApprovalRetryResult result = retries.retry(currentUser.require(), actionId, request.conversationId());
        return new ApprovalRetryView(result.pendingId(), ConnectorActionDtos.actionView(result.action()));
    }
}
