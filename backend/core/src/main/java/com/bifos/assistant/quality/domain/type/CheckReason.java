package com.bifos.assistant.quality.domain.type;

/** 기능 확인이 통과하지 못한 까닭의 고정 코드다. 모델이 쓴 글을 결과에 담지 않으려고 코드로만 남긴다. */
public enum CheckReason {
    /** 기능 마감을 넘겼다. */
    TIMED_OUT,
    /** Hermes 를 기다리는 상한에 걸렸다. */
    HERMES_TIMEOUT,
    /** 실행이 실패했다. */
    RUN_FAILED,
    /** 쓰기 도구의 승인 카드가 떴다. 확인 문항은 승인을 기다리지 않는다. */
    APPROVAL_REQUESTED,
    /** 사용자 실행 한도나 대화 잠금에 걸렸다. */
    BUSY,
    /** 서버가 다시 떠 확인이 끊겼다. */
    INTERRUPTED,
    /** 검색 도구가 끝나지 않았거나 실패했다. */
    NO_SEARCH,
    /** 답 끝 「출처」 절에 링크가 없다. */
    NO_SOURCES,
    /** 위임 자식 실행이 없다. */
    NO_CHILD,
    /** 위임 자식 실행이 성공하지 못했다. */
    CHILD_FAILED,
    /** 위임 결과가 대화에 전해지지 않았다. */
    NOT_DELIVERED,
    /** 파일 공간에 넣은 보관 줄이 없다. */
    NO_VAULT_ROW,
    /** 답에 그림 결과물이 묶이지 않았다. */
    NO_IMAGE,
    /** 미리 넣은 기억의 낱말이 답에 없다. */
    FACT_MISSING,
    /** 예약 작업 발화가 성공으로 끝나지 않았다. */
    TASK_NOT_SUCCEEDED,
    /** 원본 사진 조회 도구가 끝나지 않았거나 실패했다. */
    NO_INSPECT,
    /** 사진에 심은 글자가 답에 없다. */
    MARKER_MISSING,
    /** 도구 이름을 적지 않은 문항에서 Control Plane 도구를 찾아 부르지 않았다. */
    NO_TOOL,
    /**
     * 평가 비서의 Control Plane MCP 연결이 끊긴 채 돌았다. 에이전트 품질이 아니라 평가 환경의 문제다(docs/features/admin/agent-quality/design.md 의 「평가 환경
     * 오류」).
     */
    ENVIRONMENT,
    /** 확인에 정한 구독의 토큰이 평가 사용자에게 없다. 기능을 보내지 않았다. */
    MODEL_CREDENTIAL_MISSING,
    /** 확인에 정한 구독의 토큰이 거절됐거나 만료됐다. */
    MODEL_CREDENTIAL_REJECTED,
    /** 확인이 도는 모델의 사용 한도가 찼다. 실행의 오류 코드와 같은 이름이다. 다른 모델로 넘어가지 않는다. */
    MODEL_QUOTA_EXHAUSTED,
    /** 확인에 정한 모델을 한도와 토큰이 아닌 까닭으로 쓸 수 없다. 범주가 꺼졌거나 선언을 읽지 못했거나 서비스에 연결하지 못했다. */
    MODEL_UNAVAILABLE,
    /** 확인에 정한 모델이 아닌 모델로 돈 실행이 있다. */
    MODEL_MISMATCH,
    /** 그림 도구가 그림 서비스의 한도에 걸렸다. 그림 기능의 고장과 구분한다. */
    IMAGE_QUOTA_EXHAUSTED,
    /** 그림 서비스가 확인에 정한 모델의 provider 가 아니라 그림 기능을 건너뛰었다. 상태는 {@code SKIPPED} 다. */
    IMAGE_USES_OTHER_PROVIDER
}
