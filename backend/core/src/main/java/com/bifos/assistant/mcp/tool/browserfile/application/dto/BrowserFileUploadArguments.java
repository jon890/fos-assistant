package com.bifos.assistant.mcp.tool.browserfile.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;
import java.util.List;

/**
 * {@code browser_file_upload} 의 인자다. 누구의 파일인지와 서버의 파일 경로는 받지 않는다.
 *
 * @param ref 화면 읽기가 준 요소 번호. 화면에 없는 번호면 조작의 판정이 거절한다
 * @param files 링크 꼴이 아니면 인자 오류가 아니라 도구가 {@code INVALID_FILE} 로 답한다
 */
public record BrowserFileUploadArguments(
    @ToolField(value = "browser_page_read 로 읽은 파일 칸이나 파일을 고르는 단추의 ref", pattern = "^(?:f[1-9][0-9]{0,5})?e[1-9][0-9]{0,3}$") String ref,
    @ToolField(value = "내 파일의 link(/files?item=번호)나 이 대화에 올린 파일(attachment:번호)", minLength = 1, maxLength = 500, minItems = 1, maxItems = 10,
        uniqueItems = true) List<String> files) {
}
