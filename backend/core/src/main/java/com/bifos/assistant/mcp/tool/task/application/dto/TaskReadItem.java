package com.bifos.assistant.mcp.tool.task.application.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonUnwrapped;

/**
 * 작업 하나의 상세다. 목록의 칸이 같은 층에 나온다.
 *
 * @param instruction {@code <external-data>} 로 감싼 지시문
 * @param baseHash 지시문을 고칠 때 돌려받을 지문
 */
public record TaskReadItem(@JsonUnwrapped TaskToolItem item, String instruction, @JsonProperty("base_hash") String baseHash) {
}
