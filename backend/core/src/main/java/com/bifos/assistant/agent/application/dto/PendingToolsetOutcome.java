package com.bifos.assistant.agent.application.dto;

/** 기다리는 기본 도구를 한 번 켜 본 결과다(ADR-20261119 / image-gen-defaults). */
public enum PendingToolsetOutcome {
    /** 켰다. 이미 켜져 있던 도구도 다시 저장해 딸린 설정을 넣었다. 더 기다리지 않는다. */
    ENABLED,
    /** 그 profile 의 실행 공간이 준비되지 않았다. 운영이 정책에 등록하면 다음 차례에 켜진다. */
    SANDBOX_UNAVAILABLE,
    /** 비밀값을 요청하는 올린 스킬이 있어 기다리는 셸 계열을 켤 수 없다. 셸 계열은 더 기다리지 않고 나머지는 다음 차례에 켠다. */
    SKILL_REQUESTS_SECRETS,
    /**
     * Hermes 가 그 profile 의 설정 때문에 쓸 수 없다고 거절했다. 운영자가 profile 설정을 고치기 전에는 다시 보내도 같으므로 기다리지 않고
     * 관리자에게 한 번 알린다.
     */
    PROFILE_CONFLICT,
    /** 그룹에 공개했거나 주인이 없어 기다리는 도구 가운데 켤 수 있는 것이 없다. 기다리지 않는다. */
    NOT_ALLOWED
}
