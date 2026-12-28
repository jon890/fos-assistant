package com.bifos.assistant.notification.domain.type;

/** 알림을 누르면 갈 곳의 종류다. DB 에 이름 그대로 저장되므로 값을 바꾸면 마이그레이션이 필요하다. */
public enum NotificationTargetType {
    /** 대화. 공개 식별자로 가리킨다. */
    CONVERSATION,
    /** 예약 작업. 공개 식별자로 가리킨다. */
    TASK,
    /** 관리자의 「연결 반영 확인」 목록 화면이다. 목록이라 공개 식별자 없이 가리킨다. */
    ADMIN_CONNECTIONS,
    /** 사용자의 「외부 서비스 연결」 목록 화면이다. 목록이라 공개 식별자 없이 가리킨다. */
    CONNECTIONS,
    /** 관리자의 「서버 비밀값」 화면이다. 목록이라 공개 식별자 없이 가리킨다. */
    ADMIN_SECRETS,
    /** 사용자의 「알림」 설정 화면이다. 목록 화면이라 공개 식별자 없이 가리킨다. */
    PUSH_SETTINGS,
    /** 관리자의 「품질」 화면이다. 목록이라 공개 식별자 없이 가리킨다. */
    ADMIN_QUALITY,
    /** 사용자의 「외부 서비스 연결」 화면의 「저장한 로그인」 이다. 목록이라 공개 식별자 없이 가리킨다. */
    SAVED_LOGINS,
    /** 사용자의 「AI 구독」 설정 화면이다. 개인 구독 토큰의 거절과 만료 알림이 쓴다. 목록이라 공개 식별자 없이 가리킨다. */
    AI_SUBSCRIPTION,
    /** 관리자의 「모델」 화면이다. 개인 구독 provider 를 부르지 못한 알림이 쓴다. 목록이라 공개 식별자 없이 가리킨다. */
    ADMIN_MODELS,
    /** 실행 기록 화면. 공개 식별자 대신 루트 실행 번호({@code target_execution_id})로 가리킨다. */
    EXECUTION,
    /** 기본 대화에 남은 결과 메시지. 그 결과를 낸 루트 실행 번호({@code target_execution_id})로 가리킨다. */
    RESULT_MESSAGE,
    /** 기본 대화의 저장한 계좌 카드. 카드의 공개 식별자로 가리킨다. */
    ACCOUNT_CARD;


    /** 루트 실행 번호로 가리키는 갈 곳인가. */
    public boolean byExecution() {
        return this == EXECUTION || this == RESULT_MESSAGE;
    }


    /** 목록 화면이라 공개 식별자 없이 가리키는 갈 곳인가. */
    public boolean list() {
        return this == ADMIN_CONNECTIONS || this == CONNECTIONS || this == ADMIN_SECRETS || this == PUSH_SETTINGS
            || this == ADMIN_QUALITY || this == SAVED_LOGINS || this == AI_SUBSCRIPTION || this == ADMIN_MODELS;
    }
}
