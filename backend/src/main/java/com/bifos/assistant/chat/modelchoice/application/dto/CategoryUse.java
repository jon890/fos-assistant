package com.bifos.assistant.chat.modelchoice.application.dto;

/**
 * 한 대화에서 개인 구독 범주를 쓸 수 있는지의 판정이다. 공용 범주는 늘 쓸 수 있어 판정하지 않는다.
 *
 * <p>값마다 실행 해석이 하는 일은 Claude 구독 설계 「범주를 쓸 수 있는 조건」 의 표가 정한다.
 */
public enum CategoryUse {
    /** 쓸 수 있다. 그 profile 의 모델 목록에 provider 가 인증됨으로 있다. */
    USABLE,
    /** 토큰은 있지만 그 profile 의 모델 목록에 아직 인증됨이 아니다. 대화가 고른 범주면 그대로 보낸다. */
    NOT_AUTHENTICATED,
    /** 토큰 항목이 없거나 지우는 중이다. */
    NO_CREDENTIAL,
    /** Control Plane 이 뜬 뒤 provider 선언을 한 번도 읽지 못했다. */
    UNREADABLE,
    /** 관리자가 껐거나 채운 단계가 없거나 선언에 없다. 또는 에이전트가 요청자의 비공개 에이전트가 아니다. */
    NOT_OFFERED
}
