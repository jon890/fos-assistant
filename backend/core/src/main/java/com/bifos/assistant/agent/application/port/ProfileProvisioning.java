package com.bifos.assistant.agent.application.port;

/**
 * 에이전트가 쓸 Hermes profile 을 만들고 거둔다. 순서와 되돌리기는 {@code HermesProfileProvisioner} 가 갖는다.
 */
public interface ProfileProvisioning {

    /** profile 을 끝까지 만든다. 중간에 실패하면 만든 것을 되돌리고 그 오류를 던진다. */
    void provision(String profileName);


    /** Control Plane 이 만든 profile 을 거둔다. 하나라도 실패하면 그 오류를 그대로 던진다. */
    void deprovision(String profileName);
}
