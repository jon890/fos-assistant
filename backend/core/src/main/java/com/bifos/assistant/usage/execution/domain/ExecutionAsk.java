package com.bifos.assistant.usage.execution.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 맡은 실행이 올린 질문 카드와 답을 받아 이어 간 시도의 칸이다(docs/features/agent/delegated-ask/design.md). 저장소의 쿼리로 쓰고 읽는다. 실행 줄은
 * 끝날 때 엔티티로 다시 저장되므로 모든 칸을 읽기 전용으로 매핑해 그 저장이 질문 관련 기록을 덮지 않게 한다(rule-68). 테스트 스키마가 엔티티로 만들어져 매핑을 둔다.
 */
@Embeddable
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class ExecutionAsk {

    @Column(name = "ask_text", columnDefinition = "MEDIUMTEXT", insertable = false, updatable = false)
    private String text;

    @Column(name = "ask_key_id", insertable = false, updatable = false)
    private Long keyId;

    @Column(name = "asked_at", insertable = false, updatable = false)
    private Instant askedAt;

    @Column(name = "ask_notified_at", insertable = false, updatable = false)
    private Instant notifiedAt;

    @Column(name = "ask_answered_at", insertable = false, updatable = false)
    private Instant answeredAt;

    /** 하위 작업의 실행이 브라우저 차례에 막힌 채 끝났을 때 하위 작업의 상태 전이에서 적는다. */
    @Column(name = "browser_wait_at", insertable = false, updatable = false)
    private Instant browserWaitAt;
}
