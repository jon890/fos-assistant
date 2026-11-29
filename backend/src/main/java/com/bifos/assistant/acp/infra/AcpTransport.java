package com.bifos.assistant.acp.infra;

import java.io.InputStream;
import java.io.OutputStream;

/**
 * 런타임 프로세스 하나와 주고받는 표준 입출력이다.
 *
 * @param fromAgent 런타임이 쓰는 쪽. 줄마다 JSON-RPC 메시지 하나다
 * @param toAgent 런타임이 읽는 쪽
 * @param destroy 프로세스를 끝낸다. 여러 번 불러도 된다
 */
public record AcpTransport(InputStream fromAgent, OutputStream toAgent, Runnable destroy) {
}
