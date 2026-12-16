package com.bifos.assistant.proactive.check.application;

import com.bifos.assistant.proactive.check.config.ProactiveCheckProperties;
import com.bifos.assistant.agent.application.port.AgentConnectorBindings;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.AgentToolPolicy;
import com.bifos.assistant.agent.domain.ToolsetGroups;
import com.bifos.assistant.hermes.application.port.HermesToolsetClient;
import com.bifos.assistant.proactive.check.application.dto.CheckBlocker;
import com.bifos.assistant.proactive.check.application.dto.CheckBlockerCode;
import com.bifos.assistant.proactive.check.application.dto.CheckReadiness;
import com.bifos.assistant.shared.config.LiveProperties;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 그 에이전트로 살펴보기를 시작할 수 있는지 판정한다(ADR-080).
 *
 * <p>까닭은 {@code docs/features/proactive/proactive/flow.md} 의 「시작 전 점검」 순서대로 보고 걸린 것을 모두 모은다. 켜진 toolset 을
 * 읽다 Hermes 가 실패하면 그 예외를 그대로 올린다. 확인하지 못한 에이전트를 시작할 수 있다고 하지 않기 위해서다. 분야 지침 스킬은
 * 보지 않는다(2026-11-05 사용자 결정, ADR-080 의 분야 지침 개정).
 *
 * <p>그 에이전트에 붙은 커넥터 MCP 서버(ADR-20261204 / connector-binding)는 이 판정 앞에서 받는다. 그 서버의 도구는 Control Plane 이 호출마다
 * 판정하므로 읽기 경계를 깨지 않는다. 붙지 않은 다른 MCP 서버는 무엇을 하는지 판정하지 못해 막는다.
 */
@Component
@RequiredArgsConstructor
public class ProactiveCheckReadiness {

    /**
     * 막는 toolset 이다. {@code cronjob} 이 건 예약 작업은 Control Plane 이 세지도 멈추지도 못하고 살펴보기가 끝난 뒤에도 돈다.
     * 위임과 되묻기는 막지 않는다. 사람이 없는 실행에서는 실행 중에 {@code EventToolGuard} 가 Hermes 내장 위임과 되묻기 호출을 막는다
     * (스펙 open-agent-tools DECISION23). 목록은 배포 묶음과 함께 {@link ToolsetGroups} 의 리소스 하나에서 읽는다.
     */
    static final Set<String> ALWAYS_BLOCKED_TOOLSETS = ToolsetGroups.UNATTENDED_BLOCKED;

    private final LiveProperties<ProactiveCheckProperties> properties;
    private final HermesToolsetClient toolsets;
    private final AgentConnectorBindings connectorBindings;


    public CheckReadiness check(Agent agent) {
        List<CheckBlocker> blockers = new ArrayList<>();
        if (!properties.current().enabled()) {
            blockers.add(CheckBlocker.of(CheckBlockerCode.DISABLED));
        }
        Set<String> connectorServers = connectorBindings.connectorServers(agent.id());
        List<String> notAllowed = toolsets.readEnabled(agent.apiBaseUrl(), agent.hermesProfile()).stream()
            .filter(name -> !connectorServers.contains(name) && !allowed(name))
            .distinct()
            .sorted()
            .toList();
        if (!notAllowed.isEmpty()) {
            blockers.add(new CheckBlocker(CheckBlockerCode.TOOLSETS_NOT_ALLOWED, notAllowed));
        }
        return new CheckReadiness(blockers);
    }


    /**
     * 그 에이전트로 사건 실행을 열 수 있는지 판정한다(ADR-20261105 / event-watch). 설정 꺼짐만 본다. 켜 둔 toolset 으로 막지 않고,
     * 사건 실행 트리의 위험한 도구 호출은 fos-ctx 의 도구 판정이 막는다. 그 plugin 이 profile 에 있는지는 부르는 쪽({@code task})이
     * 설치 상태로 본다. Hermes 를 부르지 않는다.
     */
    public CheckReadiness checkEvent() {
        List<CheckBlocker> blockers = new ArrayList<>();
        if (!properties.current().enabled()) {
            blockers.add(CheckBlocker.of(CheckBlockerCode.DISABLED));
        }
        return new CheckReadiness(blockers);
    }


    /**
     * 살펴보기 에이전트에 켜 둘 수 있는 toolset 인가. Control Plane 이 아는 toolset 전부와 Control Plane MCP 를 받고
     * {@link #ALWAYS_BLOCKED_TOOLSETS} 만 막는다. 이전 설정에 남은 내장 위임도 시작은 허용하고 실행 중에 호출을 막는다.
     * 모르는 이름(다른 MCP 서버)은 무엇을 하는지 판정하지 못해 막는다. 붙은 커넥터 서버는 이 판정 앞에서 따로 받는다.
     */
    private static boolean allowed(String name) {
        // 사용자 설정에 노출하지 않는 원본 조회는 현재 실행의 대화만 읽으므로 자동 추가 뒤에도 살펴보기를 막지 않는다.
        if (AgentToolPolicy.ATTACHMENT_INSPECTION.equals(name)) {
            return true;
        }
        // 상품 페이지 도구는 웹 검색을 켠 profile 에 설정 저장 때 자동으로 붙고 웹 페이지를 읽기만 한다.
        if (AgentToolPolicy.PRODUCT_PAGE.equals(name)) {
            return true;
        }
        if (ALWAYS_BLOCKED_TOOLSETS.contains(name)) {
            return false;
        }
        return AgentToolPolicy.CONTROL_PLANE_MCP.equals(name)
            || AgentToolPolicy.DELEGATION.equals(name)
            || AgentToolPolicy.isKnown(name);
    }
}
