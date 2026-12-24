package com.bifos.assistant.connector.action.application.port;

import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.mcp.application.dto.LoginCardResult;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;

/** 사이트 변경 앞에서 멈춘 연결을 같은 실행과 사이트의 연결 키로 이어 간다. */
public interface ServiceConnectResumes {
    LoginCardResult resumeConnect(CurrentUser user, AgentExecution origin, String tabId, ServiceConnectArgs connect, String guide, boolean siteBlocked);


    boolean hasConnect(CurrentUser user, AgentExecution origin, String site);
}
