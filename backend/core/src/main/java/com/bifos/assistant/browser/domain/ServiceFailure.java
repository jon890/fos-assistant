package com.bifos.assistant.browser.domain;

/** 켜짐으로 적힌 브라우저의 컨테이너가 서비스가 거듭 죽어 끝난 것인지 본 결과다. */
public enum ServiceFailure {
    /** 서비스가 거듭 죽어 끝난 컨테이너가 아니다. */
    NOT_SERVICE,
    /** 줄을 {@code FAILED} 로 두고 되살리기 한 번으로 적었다. */
    HANDLED,
    /** 그 컨테이너가 맞지만 줄 저장이 다른 갱신과 겹쳤다. 컨테이너를 지우지 않고 다시 본다. */
    CONFLICT
}
