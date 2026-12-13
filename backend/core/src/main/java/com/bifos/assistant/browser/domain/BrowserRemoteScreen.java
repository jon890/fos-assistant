package com.bifos.assistant.browser.domain;

import java.util.Map;
import java.util.function.Consumer;
import tools.jackson.databind.JsonNode;

/** 컨테이너마다 한 연결에서 원격 화면의 사건을 받고 입력을 보낸다. 끊긴 연결의 입력은 다시 보내지 않는다. */
public interface BrowserRemoteScreen {

    Channel connect(BrowserScreenLink.Target target, Consumer<JsonNode> receive, Runnable lost);


    interface Channel {
        /** 전송 대기열에 넣는다. 더 받을 수 없으면 실패한다. */
        void send(Map<String, ?> message);


        /** 닫는 사유가 없으면 바로 끊는다. */
        void close(String reason);
    }
}
