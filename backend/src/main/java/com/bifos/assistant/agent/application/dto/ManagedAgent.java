package com.bifos.assistant.agent.application.dto;

import com.bifos.assistant.agent.domain.Agent;

/**
 * 관리 화면이 보는 에이전트 한 줄이다. 저장 클래스 대신 이 값을 넘긴다.
 *
 * <p>{@code costMode}, {@code credentialScope}, {@code visibility}, {@code color} 는 enum 이름이다.
 * {@code color} 는 없을 수 있다. {@code runtime} 은 {@link Agent#runtimeName()} 이다.
 */
public record ManagedAgent(
    Long id,
    String code,
    String name,
    String hermesProfile,
    String apiBaseUrl,
    String costMode,
    String credentialScope,
    String visibility,
    Long ownerUserId,
    boolean enabled,
    boolean proactiveCheckWritesAllowed,
    String description,
    String icon,
    String color,
    String runtime,
    boolean connectorRemoved,
    boolean primary) {

    /** 저장한 에이전트를 관리 화면 값으로 바꾼다. */
    public static ManagedAgent of(Agent agent, boolean connectorRemoved, boolean primary) {
        return new ManagedAgent(
            agent.id(),
            agent.code(),
            agent.name(),
            agent.hermesProfile(),
            agent.apiBaseUrl(),
            agent.costMode().name(),
            agent.credentialScope().name(),
            agent.visibility().name(),
            agent.ownerUserId(),
            agent.enabled(),
            agent.proactiveCheckWritesAllowed(),
            agent.description(),
            agent.icon(),
            agent.color() == null ? null : agent.color().name(),
            agent.runtimeName(),
            connectorRemoved,
            primary);
    }
}
