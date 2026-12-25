package com.bifos.assistant.mcp.tool.file.application.dto;

import org.jspecify.annotations.Nullable;

/**
 * {@code file_space_put} 이 넣은 결과다.
 *
 * @param already 전에 넣은 파일이라 다시 넣지 않았는가
 * @param title 제목이 없으면 null 이고 그대로 준다
 */
public record FileSpaceSaved(boolean saved, boolean already, @Nullable String title, String message) {
}
