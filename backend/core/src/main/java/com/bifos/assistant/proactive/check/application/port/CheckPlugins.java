package com.bifos.assistant.proactive.check.application.port;

import java.util.List;

/**
 * 살펴보는 에이전트에 붙은 플러그인을 묻는 포트다. 모델이 읽지 못한 출처를 플러그인 id 로 적게 입력에 싣는다. {@code connector} 가 {@code proactive} 보다 위
 * 패키지라 여기 두고 {@code connector} 가 구현한다.
 */
public interface CheckPlugins {

    /** 그 에이전트에 붙은 플러그인이다. 멈춘 연결도 읽지 못한 출처가 될 수 있어 상태를 가리지 않는다. id 순이다. */
    List<Attached> attachedTo(Long agentId);


    /**
     * @param connectorId 플러그인 id
     * @param title 사용자가 보는 이름. 카탈로그에서 찾지 못하면 id 다
     */
    record Attached(String connectorId, String title) {
    }
}
