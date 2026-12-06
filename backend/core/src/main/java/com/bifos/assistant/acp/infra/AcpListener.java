package com.bifos.assistant.acp.infra;

import tools.jackson.databind.JsonNode;

/** 런타임이 먼저 보내는 알림과 요청, 연결이 닫힌 것을 받는다. 연결을 읽는 스레드에서 불린다. */
interface AcpListener {

    void onNotification(String method, JsonNode params);


    /** 답할 result 를 돌려준다. 모르는 요청이면 null 이고 연결이 「그런 메서드가 없다」 로 답한다. */
    JsonNode onRequest(String method, JsonNode params);


    /** 연결이 닫혔다. 한 번만 불린다. */
    void onClosed();
}
