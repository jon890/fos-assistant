package com.bifos.assistant.connector.connection.application.port;

/** 중계로 붙은 연결을 기억하는 쪽이다. 위 하위 기능 {@code connector.secret} 이 구현한다. */
public interface ConnectorRelayConnections {

    /** 뗀 바인딩의 기억을 지운다. 기억이 없으면 아무것도 하지 않는다. */
    void forget(Long bindingId);
}
