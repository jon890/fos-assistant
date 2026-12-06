package com.bifos.assistant.hermes.application.port;

/**
 * profile 하나의 새 Hermes 실행을 잠시 막는다.
 *
 * <p>주인 바꾸기가 Hermes 의 실행 공간 주인 키를 먼저 바꾸고 데이터베이스를 나중에 커밋하는 동안, 옛 주인이 새 주인의 공간을 보는
 * 실행을 시작하지 못하게 한다(ADR-20261203 / open-tool-tiers). 막는 동안 시작하려는 실행은 {@code AGENT_BUSY} 로 거절된다.
 * Control Plane 한 대 전제다. 상태는 메모리에만 있다.
 */
public interface HermesProfileRunGate {

    /** 그 profile 의 새 실행을 막는다. 같은 profile 을 여러 번 닫으면 그만큼 열어야 풀린다. */
    void close(String profileName);


    /** {@link #close} 한 번을 푼다. */
    void open(String profileName);
}
