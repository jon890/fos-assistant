package com.bifos.assistant.admin.agent.presentation;

import com.bifos.assistant.agent.application.dto.AgentCapabilities;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.presentation.AgentDtos.AgentView;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.List;
import java.util.Map;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 관리자가 에이전트를 등록하고 고칠 때 주고받는 모양이다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class AgentAdminDtos {

    public record CreateAgentRequest(
        @NotBlank @Pattern(regexp = "[a-z0-9][a-z0-9-]{0,63}") String code,

        @NotBlank String name,
        @NotBlank String hermesProfile,
        @NotBlank String apiBaseUrl,
        @NotNull CostMode costMode,
        @NotNull CredentialScope credentialScope,
        @NotNull AgentVisibility visibility,
        String ownerEmail) {
    }

    /**
     * 에이전트의 접근 범위와 Hermes 주소를 고치는 요청이다.
     *
     * @param apiBaseUrl 새 Hermes API 주소. 비어 있으면 지금 값을 그대로 둔다. 다른 것만 고치는 요청이
     * 주소를 지우면 안 되기 때문이다
     * @param proactiveCheckWritesAllowed 「먼저 살펴보기에 쓰기 도구 허용」. 비어 있으면 지금 값을 그대로 둔다. 같은
     * 까닭이다(ADR-082)
     * @param runtime 새 런타임의 이름. 비어 있으면 지금 값을 그대로 둔다
     */
    public record UpdateAgentRequest(
        @NotNull Boolean enabled,
        @NotNull AgentVisibility visibility,
        String ownerEmail,
        String apiBaseUrl,
        Boolean proactiveCheckWritesAllowed,
        String runtime) {
    }

    /**
     * 관리 화면이 보는 에이전트 한 줄.
     *
     * <p>그룹 모델 설정은 별도 관리자 경로에서 다룬다(ADR-20261101 / model-setting).
     *
     * @param proactiveCheckWritesAllowed 「먼저 살펴보기에 쓰기 도구 허용」. 관리자 전용 값이라 사용자 응답
     * {@link AgentView} 에는 싣지 않는다(ADR-063, ADR-082)
     * @param description 한 줄 소개. 관리자 영역 상세가 남의 비공개 에이전트의 소개를 이 값으로 그린다. 없으면 null
     * @param icon 아이콘. 없으면 null
     * @param color 색 이름. 없으면 null
     * @param runtime 이 에이전트의 새 실행이 도는 런타임. 관리자 전용 값이라 사용자 응답에는 넣지 않는다
     * @param connectorRemoved 붙은 플러그인이 모두 없어져 쓸 수 없다. 목록에서만 채우고 생성과 수정 응답은 거짓이다. 어느 플러그인인지는
     * 싣지 않는다. 관리자도 남의 에이전트의 연결은 보지 않는다
     * @param primary 이 에이전트가 주인의 기본 비서다. 사용자 목록의 {@code primary}(요청자의 기본 비서)와 달리 주인을 기준으로 한다. 관리자
     * 영역이 다른 사용자의 비서를 살구빛으로 그리고 이모지와 색 고르기를 숨기는 데 쓴다. 만들기 응답은 늘 거짓이다
     */
    public record AdminAgentView(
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
        /** 만들기 응답이다. 만들기는 허용 목록이 쥔 profile 을 받지 않으므로 기본 비서가 아니다. */
        static AdminAgentView from(Agent agent) {
            return from(agent, false, false);
        }


        /** 관리 목록이다. 할 수 있는 일 가운데 플러그인이 없어졌는지만 쓴다. {@code primaryIds} 는 주인의 기본 비서인 에이전트의 번호다. */
        static List<AdminAgentView> list(
            List<Agent> agents, Map<Long, AgentCapabilities> capabilities, Set<Long> primaryIds) {
            return agents.stream()
                .map(agent -> from(
                    agent,
                    capabilities.getOrDefault(agent.id(), AgentCapabilities.NONE).connectorRemoved(),
                    primaryIds.contains(agent.id())))
                .toList();
        }


        /** 수정 응답이다. {@code primaryIds} 는 주인의 기본 비서인 에이전트의 번호다. */
        static AdminAgentView updated(Agent agent, Set<Long> primaryIds) {
            return from(agent, false, primaryIds.contains(agent.id()));
        }


        static AdminAgentView from(Agent agent, boolean connectorRemoved, boolean primary) {
            return new AdminAgentView(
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
}
