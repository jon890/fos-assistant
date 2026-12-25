package com.bifos.assistant.mcp.tool.worktree.application.dto;

import com.bifos.assistant.shared.contract.agent.WorkTreeKindView;
import com.bifos.assistant.shared.contract.chat.FinishedKindView;
import com.bifos.assistant.shared.contract.chat.FinishedStateView;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.LocalDate;
import org.jspecify.annotations.Nullable;

/** 작업 하나의 요약이다. 목록과 상세가 함께 쓴다. */
public sealed interface WorkTreeEntry {

    /**
     * 대기나 진행 중인 작업이다.
     *
     * @param line 지금 단계 한 줄
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    record Open(String key, BoardColumn column, WorkTreeKindView kind, String title, String line,
        @JsonProperty("changed_on") @Nullable LocalDate changedOn) implements WorkTreeEntry {
    }

    /**
     * 끝난 작업이다.
     *
     * @param title 제목이 없는 작업이면 null 이고 그대로 준다
     */
    record Finished(String key, BoardColumn column, FinishedKindView kind, @Nullable String title, FinishedStateView state, LocalDate day)
        implements
            WorkTreeEntry {
    }
}
