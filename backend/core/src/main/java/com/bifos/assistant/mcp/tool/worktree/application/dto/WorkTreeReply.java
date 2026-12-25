package com.bifos.assistant.mcp.tool.worktree.application.dto;

/** 작업 조회 도구 하나의 결과다. 읽지 못했으면 {@link WorkTreeFailure} 다. */
public sealed interface WorkTreeReply permits WorkTreeFound, WorkTreeDetail, WorkTreeLinkText, WorkTreeFailure {
}
