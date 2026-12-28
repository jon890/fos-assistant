package com.bifos.assistant.task.domain.type;

/**
 * {@code SKIPPED} 와 {@code FAILED} 발화의 까닭, 그리고 알릴 것 없이 끝낸 {@code SUCCEEDED} 발화의 까닭이다. DB 에 이름 그대로
 * 저장된다.
 *
 * <p>언제 붙는지는 {@code docs/features/proactive/schedule/flow.md} 의 「발화와 시작」 이 갖는다.
 */
public enum TaskRunReason {
    /** 놓친 발화를 {@code SKIP} 으로 건너뛰었다. */
    MISSED,
    /** 사용자의 하루 발화 상한에 닿았다. */
    DAILY_LIMIT,
    /** 시작하기 전에 작업을 멈추거나 지웠다. */
    PAUSED,
    /** 주인이 허용 목록에서 꺼졌다. */
    OWNER_REVOKED,
    /** 에이전트를 쓸 수 없다. */
    AGENT_UNAVAILABLE,
    /** 시작 기한 안에 turn 잠금을 얻지 못했다. */
    BUSY,
    /** 읽지 않은 보고가 있어 다음 깨우기를 건너뛰었다. */
    UNREAD_REPORT,
    /** 매일 깨우기와 사건 감지가 오늘 알릴 수 있는 횟수를 다 써 깨우기를 건너뛰었다. 발화 수를 세는 {@link #DAILY_LIMIT} 과 다르다. */
    NOTICE_LIMIT,
    /** 주인이 오늘 공용 사용량을 다 썼고 이어 갈 자기 구독이 없어 돌리지 않았다. 한도가 다시 채워져도 늦게 돌리지 않는다. */
    SHARED_QUOTA_EXHAUSTED,
    /** turn 이 예외로 끝났다. */
    FAILED,
    /** 도는 중에 서버가 다시 시작됐다. */
    INTERRUPTED,
    /** 답 전체가 {@code [SILENT]} 라 알릴 것 없이 끝냈다. {@code SUCCEEDED} 발화에 붙는다. */
    NOTHING_TO_REPORT,
    /** 아침 브리핑이 맡길 수 있는 연결이 하나도 없어 Hermes 를 부르지 않았다. */
    NO_CONNECTIONS,
    /** 아침 브리핑이나 지켜보기를 막을 도구 판정 plugin 이 기본 비서의 profile 에 없거나 읽지 못해 돌리지 않았다. */
    BLOCKED,
    /** 지켜보던 사이트가 접근을 막아 작업을 멈췄다. {@code FAILED} 발화에 붙는다. */
    SITE_BLOCKED
}
