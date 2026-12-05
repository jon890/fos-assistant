package com.bifos.assistant.agent.application.dto;

public record AgentToolView(
    String name,
    String label,
    String description,
    String tier,
    boolean enabled,
    boolean editable,
    boolean requiresPrivate,
    boolean hidden) {
}
