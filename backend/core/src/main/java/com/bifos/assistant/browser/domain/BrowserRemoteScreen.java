package com.bifos.assistant.browser.domain;

import java.util.Map;
import java.util.function.Consumer;
import tools.jackson.databind.JsonNode;

/** 컨테이너마다 한 연결에서 원격 화면의 사건을 받고 입력을 보낸다. 끊긴 연결의 입력은 다시 보내지 않는다. */
public interface BrowserRemoteScreen {

    /** 던지지 않고 답의 값으로 알린다. {@code lost} 는 이은 연결이 끊겼을 때만 부른다. */
    Connection connect(BrowserScreenLink.Target target, Consumer<JsonNode> receive, Runnable lost);


    sealed interface Connection {
    }

    record Connected(Channel channel) implements Connection {
    }

    /** 이 브라우저는 원격 화면을 주지 않는다. */
    record Unsupported() implements Connection {
    }

    /**
     * 닿지 못했다.
     *
     * @param kind 로그에 남길 원인의 종류 이름. 주소와 예외 메시지는 담지 않는다
     */
    record Unreachable(String kind) implements Connection {
    }

    interface Channel {
        /** 전송 대기열에 넣는다. 더 받을 수 없으면 실패한다. */
        void send(Map<String, ?> message);


        /** 닫는 사유가 없으면 바로 끊는다. */
        void close(String reason);
    }
}
