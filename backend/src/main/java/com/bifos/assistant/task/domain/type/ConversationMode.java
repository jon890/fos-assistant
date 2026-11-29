package com.bifos.assistant.task.domain.type;

/** 배포 전에 발화의 결과를 어느 대화에 남길지 정하던 값이다. 지금 발화는 읽지 않고 기본 대화에서 돈다(ADR-20261130 / room-results). DB 에 이름 그대로 저장된다. */
public enum ConversationMode {
    /** 발화마다 새 대화를 연다. */
    NEW_PER_RUN,
    /** 한 대화에 이어 쌓는다. */
    SINGLE
}
