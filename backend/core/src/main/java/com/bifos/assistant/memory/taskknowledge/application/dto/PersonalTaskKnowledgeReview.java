package com.bifos.assistant.memory.taskknowledge.application.dto;

/** 사용자가 읽은 개인 요령의 버전과 확인한 정리 동작이다. */
public record PersonalTaskKnowledgeReview(int expectedRevision, Action action, Long targetId, Integer targetRevision, String content) {
    public enum Action {
        KEEP,
        ARCHIVE,
        MERGE
    }
}
