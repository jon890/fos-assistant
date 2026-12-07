package com.bifos.assistant.memory.taskknowledge.application.dto;

/** 사용자가 작업 지식 목록에서 확인할 정리 후보의 까닭이다. */
public enum TaskKnowledgeCleanupReason {
    STALE,
    OVERLAP,
    FAILED,
    /** 공용 사이트 파일에 브라우저 공통 요령과 같은 줄이 남았다. 배포가 한 번 계산하고 관리자 정리 후보에만 쓴다. */
    COMMON_OVERLAP
}
