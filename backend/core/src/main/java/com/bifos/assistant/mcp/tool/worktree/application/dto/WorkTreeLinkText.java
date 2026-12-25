package com.bifos.assistant.mcp.tool.worktree.application.dto;

import com.bifos.assistant.shared.contract.common.MessageFileType;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.jspecify.annotations.Nullable;

/**
 * 링크 하나의 글이다.
 *
 * @param title 결과물의 제목. 결과 답이면 null
 * @param type 결과물의 종류. 결과 답이면 null
 * @param text 읽은 글. 글로 읽을 수 없으면 null 이고 {@code note} 가 까닭이다
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record WorkTreeLinkText(String key, String link, @Nullable String title, @Nullable MessageFileType type, @Nullable String text, @Nullable String note)
    implements
        WorkTreeReply {
}
