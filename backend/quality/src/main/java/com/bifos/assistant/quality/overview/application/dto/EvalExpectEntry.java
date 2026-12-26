package com.bifos.assistant.quality.overview.application.dto;

/**
 * 문항에 적은 기대 하나다.
 *
 * @param value 글이면 그대로, 목록이나 묶음 값이면 JSON 글
 */
public record EvalExpectEntry(String key, String value) {
}
