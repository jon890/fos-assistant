package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.shared.auth.CurrentUser;

/** 사람이 직접 누를 단추 앞에서 멈춘 탭을 그 실행의 대화로 넘긴다. */
public interface BrowserTabRequests {
    boolean handOff(CurrentUser user, Long originExecutionId, String tabId);
}
