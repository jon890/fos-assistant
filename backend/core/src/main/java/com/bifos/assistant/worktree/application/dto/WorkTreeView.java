package com.bifos.assistant.worktree.application.dto;

import java.util.List;

/**
 * 작업 보드의 대기와 진행 중 열이다(docs/features/agent/work-tree/design.md 의 「조회 API(PR1)」).
 *
 * @param waiting 사람이 답해야 멈춘 작업을 바뀐 시각 최근 것부터, 그 뒤 할 일을 기한 이른 것부터(기한 없는 것은 뒤)
 * @param running 바뀐 시각 최근 것부터
 */
public record WorkTreeView(List<WorkTreeItem> waiting, List<WorkTreeItem> running) {

    public WorkTreeView {
        waiting = List.copyOf(waiting);
        running = List.copyOf(running);
    }
}
