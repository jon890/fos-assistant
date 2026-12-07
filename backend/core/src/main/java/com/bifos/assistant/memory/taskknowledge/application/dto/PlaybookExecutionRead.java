package com.bifos.assistant.memory.taskknowledge.application.dto;

/** 실행이 읽은 사이트와 절, 당시의 공용 파일 버전이다. */
public record PlaybookExecutionRead(String site, String section, String version, boolean index) {
}
