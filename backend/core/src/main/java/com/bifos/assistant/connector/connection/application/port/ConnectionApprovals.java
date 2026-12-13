package com.bifos.assistant.connector.connection.application.port;

import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.domain.ListedTools;
import java.time.Instant;

/**
 * 연결을 해제하거나 다시 등록하거나 에이전트에서 뗄 때 그 연결에 걸린 승인 줄과 상시 허락을 정리한다.
 *
 * <p>구현은 위 하위 기능 {@code connector.approval} 이 갖는다. 연결 쪽은 승인 줄의 상태를 모른다.
 */
public interface ConnectionApprovals {

    /**
     * 그 연결의 답을 기다리는 줄을 모두 거절하고 유효한 상시 허락을 거둔다. 연결을 해제하거나 값을 다시 등록하는 트랜잭션 안에서
     * 부른다. 실행 중인 줄이 있으면 {@code CONNECTOR_ACTION_EXECUTING} 으로 거절한다.
     */
    void rejectPendingFor(ConnectorConnection connection, Instant now);


    /**
     * 그 에이전트에서 연결을 뗄 때 그 에이전트의 실행이 판정한 줄만 거절한다. 상시 허락은 건드리지 않는다. 트랜잭션 안에서 부른다.
     */
    void rejectPendingFor(ConnectorConnection connection, Long agentId, Instant now);


    /** 표준 플러그인 연결 확인이 받은 도구 목록에서 읽기 표시가 없는 도구의 상시 허락을 거둔다. 연결 확인의 트랜잭션 안에서 부른다. */
    void revokeUnmarkedGrants(ConnectorConnection connection, ListedTools listed, Instant now);
}
