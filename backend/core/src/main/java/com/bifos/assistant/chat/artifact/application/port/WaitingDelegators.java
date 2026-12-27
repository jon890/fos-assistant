package com.bifos.assistant.chat.artifact.application.port;

import java.time.Instant;
import java.util.Set;

/**
 * 맡긴 일의 결과를 도구 호출 안에서 기다리기만 하는 실행을 묻는 port 다. 기다리는 실행도 상태는 도는 중이라, 파일을 고칠 수 있었던 실행과 가리는 데 쓴다.
 * 맡기기는 {@code orchestration} 이 갖고 {@code chat} 보다 위층이라 {@code orchestration} 이 구현한다.
 */
public interface WaitingDelegators {

    /** {@code at} 이나 그 전에 기다리기 시작해 지금도 기다리는 실행의 번호다. */
    Set<Long> waitingSince(Instant at);
}
