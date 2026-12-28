package com.bifos.assistant.mcp.tool.file.application.dto;

import org.jspecify.annotations.Nullable;

/**
 * 비서가 읽도록 실행 공간에 놓은 문서다. 내용은 없다.
 *
 * @param format 확장자
 * @param path 파일 도구나 셸로 열 경로
 */
public record FileSpaceDocument(String title, @Nullable String description, String link, String format, String path) {
}
