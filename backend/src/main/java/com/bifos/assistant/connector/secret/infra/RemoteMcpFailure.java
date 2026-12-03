package com.bifos.assistant.connector.secret.infra;

/** 원격 MCP 서버가 낸 메시지를 읽지 못했다. 메시지는 까닭 낱말 하나이고 주소와 본문을 담지 않는다. */
public final class RemoteMcpFailure extends Exception {

    public RemoteMcpFailure(String reason) {
        super(reason, null, false, false);
    }
}
