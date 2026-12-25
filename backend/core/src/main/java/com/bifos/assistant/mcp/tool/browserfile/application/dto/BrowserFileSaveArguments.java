package com.bifos.assistant.mcp.tool.browserfile.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;
import org.jspecify.annotations.Nullable;

/**
 * {@code browser_file_save} 의 인자다. 누구의 것인지는 받지 않는다.
 *
 * @param title 「내 파일」 에 보일 제목
 * @param file 앞서 받은 파일을 고를 때의 이름. 없으면 방금 받은 파일이다
 */
public record BrowserFileSaveArguments(
    @ToolField(value = "내 파일에 보일 짧은 한국어 제목", blankAsAbsent = true) @Nullable String title,
    @ToolField(value = "앞서 받은 파일을 저장할 때만 쓴다. 이 도구가 EARLIER_FILE 로 알려 준 파일 이름을 그대로 적는다", blankAsAbsent = true) @Nullable String file) {
}
