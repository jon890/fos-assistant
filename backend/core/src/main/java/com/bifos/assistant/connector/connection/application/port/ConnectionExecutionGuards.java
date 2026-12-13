package com.bifos.assistant.connector.connection.application.port;

import com.bifos.assistant.hermes.application.dto.ConnectorManifest;

/**
 * 설치할 때 카탈로그의 최소 보호 선언을 검사하고 그 protocol 을 읽는다.
 *
 * <p>구현은 위 하위 기능 {@code connector.financial} 이 갖는다. 연결 쪽은 보호 선언의 모양을 모른다.
 */
public interface ConnectionExecutionGuards {

    /** 선언을 검사하고 protocol 을 돌려준다. 선언이 계약에 맞지 않으면 {@link IllegalArgumentException} 을 던진다. */
    String protocol(ConnectorManifest manifest);
}
