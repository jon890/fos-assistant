package com.bifos.assistant.notification.domain.type;

/**
 * 알림의 종류다(ADR-070). DB 에 이름 그대로 저장되므로 값을 바꾸면 마이그레이션이 필요하다.
 *
 * <p>언제 만드는지는 {@code docs/features/proactive/attention/flow.md} 의 「알림 종류」 가 갖는다.
 */
public enum NotificationKind {
    /** 승인이 필요한 커넥터 호출이 새 승인 줄을 만들었다. */
    APPROVAL_REQUESTED,
    /** 그 승인 줄이 답을 받지 못해 만료됐다. */
    APPROVAL_EXPIRED,
    /** 예약 작업의 발화가 답을 마쳤다. */
    TASK_SUCCEEDED,
    /** 예약 작업의 발화가 실패했다. */
    TASK_FAILED,
    /** 예약 작업의 발화를 열지 않고 건너뛰었다. */
    TASK_SKIPPED,
    /** 정의 어긋남 점검이 다시 맞춘 연결에 관리자가 할 일이 남았다. */
    CONNECTOR_REINSTALLED,
    /** 사건 감지가 연 살펴보기가 알릴 항목을 골랐다. 조용한 시간에 미룬 것을 아침에 묶어 낸 것도 이 종류다(ADR-20261105 / event-watch). */
    EVENT_CHECK_REPORTED,
    /** 사건 감지의 목록 조회가 연결 문제로 정한 횟수만큼 연달아 실패했다. 다시 연결해야 한다. */
    EVENT_WATCH_FAILED,
    /** 플러그인이 사람이 해야 하는 화면에서 멈춰 「내 브라우저」 화면을 넘겼거나, 저장한 계좌의 카드가 답을 기다린다. 그 카드가 닫히면 읽음이 된다. */
    HANDOFF_REQUESTED,
    /** Control Plane 이 기본 비서에 스스로 켜려던 기본 도구를 켜지 못했다. 관리자가 할 일이 남았다. */
    DEFAULT_TOOLS_PENDING,
    /** 단추로 만든 연결의 갱신을 서비스가 거절했다. 다시 연결하면 읽음이 된다(ADR-20261120 / connector-oauth). */
    CONNECTOR_RECONNECT_REQUIRED,
    /** 서비스가 OAuth 앱 자격을 거절했다. 관리자가 그 앱 설정을 바꾸면 읽음이 된다(ADR-20261120 / connector-oauth). */
    CONNECTOR_OAUTH_APP_REJECTED,
    /** 관리자가 VAPID 키를 새로 만들어 이 사용자의 웹 푸시 기기가 모두 해제됐다. 푸시로는 보내지 않는다(서버 비밀값 스펙 REQ6). */
    PUSH_DEVICES_RESET,
    /** 배포 뒤 확인에서 기능이 하나라도 실패했다. 다음 확인이 통과해도 읽음으로 바꾸지 않는다(docs/features/admin/agent-quality/design.md). */
    QUALITY_CHECK_FAILED,
    /** 아침 브리핑이 기본 대화에 답을 남겼다. 본문은 모델이 쓴 핵심 한 줄이고 조용한 시간에 끝난 브리핑은 그 시간이 끝나면 낸다(알림 스펙 DECISION25). */
    MORNING_BRIEFING,
    /** 저장한 로그인을 꺼내려는 것을 막았다. 같은 사이트의 읽지 않은 알림이 있으면 더하지 않는다(in-chat-login 설계 DECISION13). */
    SAVED_LOGIN_BLOCKED,
    /** 배포가 끊길 일이 없다는 답을 받은 뒤 정한 시간 안에 받지 않기를 풀지 않아 서버가 풀었다. 관리자에게만 간다(무중단 배포 스펙 REQ7). */
    DEPLOY_NOT_RELEASED,
    /** 개인 구독 토큰이 거절돼 「다시 넣어 주세요」 가 됐다. 다시 넣기 전까지 하나만 간다(Claude 구독 스펙 REQ8). */
    SUBSCRIPTION_TOKEN_REJECTED,
    /** 개인 구독 토큰이 곧 끝난다. 넣은 날마다 하나만 간다(Claude 구독 스펙 REQ9). */
    SUBSCRIPTION_TOKEN_EXPIRING,
    /** 개인 구독 provider 를 부르지 못했고 다시 쓰기로 고쳐지지 않았다. 관리자에게만 가고 읽지 않은 것이 있으면 더하지 않는다(Claude 구독 스펙 REQ7). */
    SUBSCRIPTION_UNAVAILABLE,
    /** 오늘 공용 사용량을 다 써 새 부탁이 자기 구독으로 넘어갔다. 서비스 시간대의 하루에 하나만 간다(하루 한도 스펙 REQ5). */
    SHARED_QUOTA_SWITCHED,
    /** 맡은 실행이 질문 카드를 올렸다. 답하거나 그 일이 끝나 질문이 닫히면 읽음이 된다(docs/features/agent/delegated-ask/design.md 의 「알림」). */
    DELEGATED_QUESTION,
    /** 사람이 없는 실행이 셸 계열을 썼다는 옛 알림이다. 2026-12-11 부터 만들지 않는다(알림 스펙 DECISION25). 저장된 옛 줄을 읽으려고 값을 남긴다. */
    SHELL_USED
}
