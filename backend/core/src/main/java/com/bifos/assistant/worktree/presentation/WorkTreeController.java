package com.bifos.assistant.worktree.presentation;

import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.worktree.application.WorkTreeService;
import com.bifos.assistant.worktree.application.dto.WorkTreeView;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 작업 보드의 대기와 진행 중 열 경로다. 계약은 docs/features/agent/work-tree/design.md 의 「조회 API(PR1)」 가 갖는다. 주인은 웹 토큰의 사용자이고 인자가
 * 없다. 관리자 경로와 그룹 경로를 두지 않는다(스펙 DECISION12).
 */
@RestController
@RequestMapping("/api/v1/work-tree")
@RequiredArgsConstructor
public class WorkTreeController {
    private final WorkTreeService workTree;
    private final CurrentUserProvider currentUser;


    @GetMapping
    public WorkTreeView list() {
        return workTree.of(currentUser.require());
    }
}
