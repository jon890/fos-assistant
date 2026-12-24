package com.bifos.assistant.memory.taskknowledge.application.dto;

/**
 * 실행 트리가 읽은 절이다.
 *
 * @param base 읽은 본문의 지문. 읽을 때 그 절이 없었으면 null 이다
 */
public record SectionRead(String base) {
}
