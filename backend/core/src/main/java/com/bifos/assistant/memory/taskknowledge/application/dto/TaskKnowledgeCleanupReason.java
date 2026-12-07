package com.bifos.assistant.memory.taskknowledge.application.dto;

/** 사용자가 작업 지식 목록에서 확인할 정리 후보의 까닭이다. */
public enum TaskKnowledgeCleanupReason {
    STALE,
    OVERLAP,
    FAILED
}
