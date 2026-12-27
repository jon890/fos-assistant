package com.bifos.assistant.mcp.tool.connector.application.port;

import com.bifos.assistant.mcp.tool.connector.application.dto.ConnectionResumeStatus;

/** 연결 준비를 기다리던 일을 준비가 끝난 뒤 이어 갈지 비서가 정한 답을 받는 곳이다. 기다림을 저장하는 {@code connector.ready} 가 구현한다. */
public interface ConnectionResumes {

    /**
     * 이 실행의 답이 끝나면 기다림을 다시 걸지 정한다. 이 실행이 준비 중이라고 안내받은 서비스만 받는다.
     *
     * @param executionId 도구를 부른 실행. 대화에 답하는 실행이 아니면 안내받은 것이 없다
     * @param resume 이어 가면 참, 앞서 정한 것을 거두면 거짓
     */
    ConnectionResumeStatus decide(Long executionId, String connectorId, boolean resume);
}
