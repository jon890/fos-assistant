package com.bifos.assistant.mcp.tool.browserfile.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;
import org.jspecify.annotations.Nullable;

/**
 * {@code browser_file_save} 의 인자다. 어느 파일과 누구의 것인지는 받지 않는다.
 *
 * @param title 「내 파일」 에 보일 제목
 */
public record BrowserFileSaveArguments(
    @ToolField(value = "내 파일에 보일 짧은 한국어 제목", blankAsAbsent = true) @Nullable String title) {
}
