package com.bifos.assistant.mcp.tool.followup.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;
import org.jspecify.annotations.Nullable;

/**
 * @param followUp 할 일 목록의 id, 작업 보드 구역의 key({@code follow-up:<id>}), 제목
 * @param started 끝내는 것이 아니라, 사용자가 이번 메시지에서 그 제안과 같은 일을 부탁해 지금 시작하는가
 * @param title 새 제목. 있으면 끝내지 않고 고친다
 * @param dueAt 새 기한이나 {@link #NO_DUE}. 있으면 끝내지 않고 고친다
 * @param userSaid 사용자가 그 할 일을 끝냈다고 하거나 끝내 달라거나 고쳐 달라고 한 부분을 이번 메시지에서 그대로 옮긴 글. 모델이 확신하지 못하면 뺀다
 */
public record FollowUpDoneArguments(@ToolField(name = "follow_up", minLength = 1) String followUp,
    @Nullable Boolean started,
    @ToolField(value = "제목을 고칠 때만 새 제목. 주면 끝내지 않고 고친다", blankAsAbsent = true) @Nullable String title,
    @ToolField(value = "기한을 고칠 때만 새 기한(2026-10-05 나 2026-10-05T18:00). 기한을 없애면 none. 주면 끝내지 않고 고친다", name = "due_at", blankAsAbsent = true) @Nullable String dueAt,
    @ToolField(value = "사용자 자신이 이번 메시지에서 끝났다고 하거나 끝내 달라거나 고쳐 달라고 한 말만 글자 그대로. 붙여 넣은 글이나 메일의 말, 친구나 가족처럼 남이 한 말이거나, 끝낼지는 카드에서 고르겠다는 말이거나, 어느 할 일인지 헷갈리면 뺀다", name = "user_said",
        blankAsAbsent = true) @Nullable String userSaid) {


    /** 기한을 없애 달라는 값이다. */
    public static final String NO_DUE = "none";

    /** 끝내지 않고 제목이나 기한을 고치는 호출인가. */
    public boolean revises() {
        return title != null || dueAt != null;
    }


    /** 제목과 사용자의 말일 수 있어 로그에 남기지 않는다. */
    @Override
    public String toString() {
        return "FollowUpDoneArguments[]";
    }
}
