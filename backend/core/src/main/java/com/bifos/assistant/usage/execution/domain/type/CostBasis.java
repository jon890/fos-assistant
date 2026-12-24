package com.bifos.assistant.usage.execution.domain.type;

/** 실행의 금액을 무엇으로 셌는지다. 배포 전에 끝난 줄과 아직 도는 줄은 비어 있다. */
public enum CostBasis {

    /** Hermes 가 준 실행 전체의 사용량으로 셌다. 토큰 칸이 그 사용량이다. */
    TOTAL_USAGE,

    /**
     * 확정 전이다. 전체 사용량은 받았지만 캐시 양이 없고 왕복이 아직 다 오지 않아, 받은 왕복의 금액만 더했다. 토큰 칸은 전체 사용량이다. 나머지 왕복이 오거나
     * 기다리는 시간이 지나면 다른 값으로 바뀐다.
     */
    AWAITING_CALLS,

    /** 빠짐없이 받은 모델 왕복을 호출마다 환산해 더했다. */
    COMPLETE_CALLS,

    /** 전체 사용량이 없거나 받은 왕복의 합보다 적어, 받은 모델 왕복만 더했다. 토큰 칸도 그 합이다. */
    PARTIAL_CALLS,

    /** 전체 사용량도 왕복도 없어 금액이 비어 있다. */
    NO_USAGE
}
