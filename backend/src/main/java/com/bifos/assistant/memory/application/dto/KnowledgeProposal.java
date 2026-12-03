package com.bifos.assistant.memory.application.dto;

/** 검토 화면에 보이는 지식 문서 제안의 작업과 대상이다. */
public record KnowledgeProposal(Kind kind, Long targetId) {
    public enum Kind {
        NEW,
        UPDATE,
        ARCHIVE
    }
}
