package com.bifos.assistant.connector.site.application.dto;

/** 연결을 마친 플러그인을 비서가 지금 쓸 수 있는가. */
public enum ConnectorReadiness {
    /** 쓸 수 있다. */
    USABLE,
    /** 붙이는 중이거나 재시작을 기다린다. 서버가 스스로 마친다. */
    PREPARING,
    /** 연결은 있는데 붙은 에이전트가 아직 없다. 서버가 다시 붙일 수 있지만 끝내 붙지 않을 수도 있어 기다리는 쪽이 한도를 둔다. */
    UNATTACHED,
    /** 에이전트에 붙었지만 연결 확인이 실패해 도구가 거절된다. 사용자가 다시 확인하면 쓸 수 있어 기다리는 쪽이 한도를 둔다. */
    UNVERIFIED,
    /** 준비가 실패했거나 멈췄다. 사람이 연결 화면에서 다시 확인해야 한다. */
    FAILED,
    /** 연결을 끊었거나 연결이 없다. */
    GONE
}
