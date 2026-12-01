package com.bifos.assistant.task.application.dto;

import com.bifos.assistant.agent.domain.Agent;

/**
 * 플러그인이 선언한 정기 작업으로 만든 작업이 발화할 때 맡을 곳이다(docs/features/proactive/spending-review/design.md 의 「발화」).
 *
 * @param agent {@code DELEGATE} 일 때 맡을 전문 에이전트. 아니면 null
 * @param skill 선언한 스킬 이름. {@code FAILED} 는 null 이다
 */
public record ConnectorTaskRoute(Kind kind, Agent agent, String skill) {

    /** 맡을 곳의 갈래다. */
    public enum Kind {
        /** 그 연결이 붙은 전문 에이전트에게 선언한 스킬로 맡긴다. */
        DELEGATE,
        /** 기본 비서에만 붙은 배포 전 연결이다. 기본 비서의 turn 으로 {@code /<skill> <지시>} 를 돌린다. */
        PRIMARY_SKILL,
        /** 맡을 에이전트가 없다. {@code SKIPPED}({@code AGENT_UNAVAILABLE}) 다. */
        UNAVAILABLE,
        /** 카탈로그나 스킬 목록을 읽지 못했다. 도구 없이 쓴 답이 알림으로 나가지 않게 {@code FAILED} 다. */
        FAILED
    }
}
