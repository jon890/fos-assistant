package com.bifos.assistant.worktree.application;

import com.bifos.assistant.connector.handoff.application.dto.TaskCardProgress;
import com.bifos.assistant.worktree.application.dto.WorkTreeItem;
import com.bifos.assistant.worktree.application.dto.WorkTreeNow;
import com.bifos.assistant.worktree.domain.WorkTreeLine;
import java.time.LocalDateTime;
import java.time.ZoneId;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 작업 하나를 비서에게 주는 한 줄({@link WorkTreeLine})로 옮긴다. 매 turn 구역과 조회 도구가 같은 글을 쓴다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class WorkTreeLines {
    private static final String WORK_KEY = "work:";


    static String text(WorkTreeItem item, ZoneId zone) {
        WorkTreeNow now = item.now();
        LocalDateTime due = now == null || now.dueAt() == null ? null : LocalDateTime.ofInstant(now.dueAt(), zone);
        return new WorkTreeLine(item.column(), item.kind(), item.key().startsWith(WORK_KEY), item.title(), now == null ? null : now.waitFor(),
            now == null ? null : now.need(), now == null ? null : now.label(), now == null ? null : now.refusal(), now != null && now.retry(),
            now == null ? null : now.done(), now == null ? null : now.total(), due, progress(now), item.key()).text();
    }


    /** 진행 한 줄이다. 플러그인 도구의 서비스 이름과 도구 제목만 쓴다. 맡은 에이전트의 중간 안내 글은 쓰지 않는다. */
    private static String progress(WorkTreeNow now) {
        TaskCardProgress progress = now == null ? null : now.progress();
        if (progress == null || progress.connector() == null || progress.connector().service() == null) {
            return null;
        }
        String title = progress.connector().title();
        return title == null || title.isBlank() ? progress.connector().service() : progress.connector().service() + " " + title;
    }
}
