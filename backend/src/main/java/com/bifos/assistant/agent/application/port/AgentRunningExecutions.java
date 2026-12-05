package com.bifos.assistant.agent.application.port;

/**
 * 에이전트에 끝나지 않은 실행이 있는지 본다(ADR-20261203 / open-tool-tiers).
 *
 * <p>{@code usage} 가 {@code agent} 보다 위라 port 를 여기 두고 {@code usage} 가 구현한다. 그룹 공개 에이전트를 비공개로 되돌려 실행
 * 공간이 에이전트 공간에서 주인 공간으로 바뀔 때, 공개 상태에서 그룹 사용자가 시작한 실행이 주인 공간을 이어받지 않게 하려고 쓴다.
 */
public interface AgentRunningExecutions {

    /**
     * 이 에이전트의 실행 가운데 아직 {@code RUNNING} 인 것이 있거나, 실행 줄은 닫혔지만 그 profile 에서 원격 run 이 끝났는지 확인하지
     * 못한 것이 있는가.
     */
    boolean anyRunning(Long agentId, String profile);
}
