package com.bifos.assistant.orchestration.subtask.application.dto;

/** 닫힌 질문의 까닭이다. 화면이 닫힘 문구를 고른다(docs/features/agent/delegated-ask/design.md 의 「질문의 상태」). */
public enum AskClosedReason {
    /** 사람이 그만둔 일이다. "그만둔 일이에요" */
    STOPPED,
    /** 실패했거나 앞 작업 때문에 하지 못한 일이다. "끝나지 못한 일이에요" */
    ENDED
}
