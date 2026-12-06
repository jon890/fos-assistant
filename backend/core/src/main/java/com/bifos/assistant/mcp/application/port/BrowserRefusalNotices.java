package com.bifos.assistant.mcp.application.port;

/** 비서의 브라우저 사용을 막은 까닭을 대화에 남긴다. */
public interface BrowserRefusalNotices {

    void post(Long executionId, Long conversationId, Reason reason);


    enum Reason {
        USER_OFF,
        ADMIN_OFF,
        BROWSER_CAPACITY
    }
}
