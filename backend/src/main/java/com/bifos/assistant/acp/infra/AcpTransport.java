package com.bifos.assistant.acp.infra;

import java.io.InputStream;
import java.io.OutputStream;

/**
 * 런타임 프로세스 하나와 주고받는 표준 입출력이다.
 *
 * @param fromAgent 런타임이 쓰는 쪽. 줄마다 JSON-RPC 메시지 하나다
 * @param toAgent 런타임이 읽는 쪽
 * @param destroy 우리가 연결을 닫기로 해 프로세스를 끝낸다. 여러 번 불러도 된다
 * @param ended 런타임이 출력을 닫았거나 입력이 끊겨 연결을 닫을 때 남은 프로세스를 치운다. 스스로 끝나기를 잠시 기다린 뒤에만 강제로
 * 끝내고, 종료 기록에 「우리가 끝냈다」 를 남기지 않는다
 */
public record AcpTransport(InputStream fromAgent, OutputStream toAgent, Runnable destroy, Runnable ended) {

    /** 끝내는 방법이 하나뿐인 운반이다. 가짜 런타임처럼 종료를 기록하지 않는 쪽이 쓴다. */
    public AcpTransport(InputStream fromAgent, OutputStream toAgent, Runnable destroy) {
        this(fromAgent, toAgent, destroy, destroy);
    }
}
