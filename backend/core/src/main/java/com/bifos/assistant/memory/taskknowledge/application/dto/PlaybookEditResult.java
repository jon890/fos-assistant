package com.bifos.assistant.memory.taskknowledge.application.dto;

/** 저장한 파일이거나 버전이 충돌했을 때 확인해야 할 현재 파일이다. */
public record PlaybookEditResult(PlaybookFileHistory history, boolean conflict) {
}
