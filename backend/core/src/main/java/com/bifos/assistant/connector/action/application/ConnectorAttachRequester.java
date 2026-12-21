package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.application.SpecialistAgentCreator;
import com.bifos.assistant.connector.connection.domain.SpecialistIntroductions;
import com.bifos.assistant.connector.connection.application.dto.BoundAgentSummary;
import com.bifos.assistant.connector.connection.application.dto.ConnectorSummary;
import com.bifos.assistant.connector.connection.application.dto.SpecialistAgent;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.mcp.application.port.ConnectorAttachRequests;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Component;

/**
 * 「그 서비스만 맡는 새 전문 에이전트를 만들어 붙이기」 를 승인 카드 없이 한다(비서 중심 대화 스펙 REQ9, ADR-20261203 / money-only-approval).
 * 붙일 수 없으면 까닭과 안내할 화면을 돌려준다.
 *
 * <p>연결은 전문 에이전트에만 붙인다. 그 연결이 붙은 전문 에이전트가 있으면 만들지 않고 그 에이전트를 알려 모델이 맡기게 한다. 기본 비서에만
 * 붙어 있으면(배포 전부터 붙은 연결) 그대로 쓴다(DECISION7). 만들기는 연결 뒤 「전문 에이전트 만들기」 와 같은
 * {@link SpecialistAgentCreator} 가 한다. 설치 호출을 보내므로 트랜잭션 안에서 부르지 않는다. 차례와 값은 {@code docs/features/chat/assistant-hub/design.md} 의 「PR3」 이 갖는다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class ConnectorAttachRequester implements ConnectorAttachRequests {
    /** 셸이 필요한 플러그인이라 새 에이전트에 셸 도구를 켰을 때 사용자에게 알릴 글이다. 이 길에서 그 사실을 알리는 유일한 자리다. */
    static final String SHELL_ENABLED = "이 에이전트에 명령 실행, 파일, 코드 실행 도구를 켰어요. 에이전트 도구 화면에서 끌 수 있어요";
    private static final String CONNECTIONS = "/connections";

    private final ConnectorConnectionService connections;
    private final AgentService agents;
    private final PrimaryAgents primaryAgents;
    /** 바인딩 서비스가 승인 서비스를 쓴다. 생성 순환을 피하려고 부를 때 꺼낸다. */
    private final ObjectProvider<SpecialistAgentCreator> creators;


    @Override
    public Map<String, Object> attach(CurrentUser user, String connectorId) {
        return attach(user, connectorId, true);
    }


    private Map<String, Object> attach(CurrentUser user, String connectorId, boolean allowCreate) {
        Optional<ConnectorSummary> found = connections.catalog(user).stream()
            .filter(ConnectorSummary::available)
            .filter(summary -> summary.id().equals(connectorId))
            .findFirst();
        if (found.isEmpty()) {
            return result("not_found", "그런 서비스가 없다. 만들지 않았다. connector_list 로 id 를 다시 확인하거나 link 의 화면을 안내한다.", CONNECTIONS);
        }
        ConnectorSummary summary = found.get();
        String screen = CONNECTIONS + "/" + summary.id();
        if (summary.myStatus() != ConnectionStatus.READY) {
            return result("not_connected",
                "이 서비스의 계정 연결이 아직 준비되지 않았다. 만들지 않았다. link 의 화면에서 계정을 연결하라고 안내한다.", screen);
        }
        Optional<String> primary = primaryAgents.of(user).map(Agent::code);
        Map<String, BoundAgentSummary> bound = summary.bindings().stream()
            .collect(Collectors.toMap(BoundAgentSummary::agentCode, binding -> binding, (first, second) -> first));
        // 요청자가 쓸 수 있고 켜진 에이전트만 본다. 맡기기(agent_list)와 같은 기준이다. 지금 쓸 수 있는 붙임을 먼저 고른다.
        Optional<Agent> specialist = agents.readableBy(user).stream()
            .filter(agent -> bound.containsKey(agent.code()))
            .filter(agent -> primary.filter(agent.code()::equals).isEmpty())
            .min(Comparator.comparing(agent -> !ready(bound.get(agent.code()))));
        if (specialist.isPresent()) {
            boolean ready = ready(bound.get(specialist.get().code()));
            Map<String, Object> body = result(SPECIALIST_ATTACHED, ready
                ? "이 서비스는 이미 전문 에이전트에 붙어 있다. 만들지 않았다. agent_delegate 로 agent_code 의 에이전트에게 맡긴다."
                : "이 서비스는 이미 전문 에이전트에 붙었고 반영을 기다리는 중이다. 만들지 않았다. 아직 맡기지 말고 조금 뒤에 쓸 수 있다고 알린다.",
                null);
            body.put("agent_code", specialist.get().code());
            body.put("agent_name", specialist.get().name());
            body.put("agent_status", ready ? "ready" : "pending");
            return body;
        }
        Optional<BoundAgentSummary> onPrimary = summary.bindings().stream()
            .filter(binding -> primary.filter(binding.agentCode()::equals).isPresent())
            .findFirst();
        if (onPrimary.isPresent()) {
            // 기본 비서에 붙어 있다. 배포 전부터 붙은 연결은 그대로 쓴다(DECISION7).
            boolean ready = ready(onPrimary.get());
            Map<String, Object> body = result(ALREADY_ATTACHED,
                ready ? "이미 이 에이전트에 붙어 있고 지금 쓸 수 있다. 만들지 않았다."
                    : "이미 이 에이전트에 붙어 있고 반영을 기다리는 중이다. 만들지 않았다. 조금 뒤에 쓸 수 있다고 알린다.",
                null);
            body.put("thisAgent", ready ? "ready" : "pending");
            return body;
        }
        if (!summary.bindings().isEmpty()) {
            return result("specialist_unavailable",
                "이 서비스는 지금 쓸 수 없는 전문 에이전트(꺼졌거나 공개 범위가 바뀐 에이전트)에 붙어 있다. 만들지 않았다. link 의 화면에서 "
                    + "그 에이전트를 확인하라고 안내한다.",
                screen);
        }
        return allowCreate ? create(user, summary, screen) : changed(screen);
    }


    private Map<String, Object> create(CurrentUser user, ConnectorSummary summary, String screen) {
        Optional<SpecialistAgent> made;
        try {
            made = creators.getObject().createOnce(user, summary.id(),
                SpecialistIntroductions.introduction(SpecialistIntroductions.name(summary.title()), summary.title()));
        } catch (ApiException ex) {
            log.info("connector attach refused userId={} code={}", user.id(), ex.code());
            return result(FAILED, refusal(ex.code()), screen);
        }
        if (made.isEmpty()) {
            // 잠금을 기다리는 동안 다른 요청이 붙였으면 그 담당을 알려 준다. 새로 만들기는 반복하지 않는다.
            return attach(user, summary.id(), false);
        }
        if (!made.get().connection().bound()) {
            return changed(screen);
        }
        SpecialistAgent specialist = made.get();
        boolean restart = specialist.connection().restartRequired();
        boolean ready = !restart && specialist.connection().status() == BindingStatus.READY;
        log.info("connector attached userId={} agentCode={} ready={}", user.id(), specialist.agentCode(), ready);
        Map<String, Object> body = result(ATTACHED, ready
            ? "이 서비스를 맡는 새 전문 에이전트를 만들어 붙였다. 바로 쓸 수 있다. 함께 부탁한 일이 있으면 agent_delegate 로 agent_code 의 에이전트에게 맡긴다."
            : restart ? "이 서비스를 맡는 새 전문 에이전트를 만들어 붙였다. 아직 맡기지 말고 관리자가 반영을 확인하면 쓸 수 있다고 알린다."
                : "이 서비스를 맡는 새 전문 에이전트를 만들어 붙였다. 아직 맡기지 말고 몇 분 안에 쓸 수 있다고 알린다.",
            null);
        body.put("agent_code", specialist.agentCode());
        body.put("agent_name", specialist.agentName());
        body.put("agent_status", ready ? "ready" : "pending");
        if (specialist.shellEnabled()) {
            body.put("notice", SHELL_ENABLED);
        }
        return body;
    }


    /** 화면의 붙이기 오류와 같은 까닭이다(web 의 {@code connection.ts}). */
    private static String refusal(ErrorCode code) {
        String reason = switch (code) {
            // 설치 호출이 실패했다. 만든 에이전트는 거뒀다.
            case CONNECTOR_OPERATION_FAILED -> "반영을 확인하지 못했다. link 의 화면에서 상태를 확인하라고 안내한다.";
            case CONNECTOR_NOT_CONNECTED -> "link 의 화면에서 연결을 확인하라고 안내한다.";
            case CONNECTOR_SINGLE_BINDING -> "이 연결은 다른 에이전트에 붙어 있다. link 의 화면에서 확인하라고 안내한다.";
            case CONNECTOR_BIND_CONFLICT, SKILL_NAME_TAKEN -> "다른 연결이나 스킬과 이름이 겹친다.";
            case CONNECTOR_PROFILE_NOT_READY, AGENT_SANDBOX_UNAVAILABLE -> "에이전트가 연결을 받을 준비가 되지 않았다. 관리자에게 알리라고 안내한다.";
            case AGENT_BUSY -> "다른 설정 변경이 끝난 뒤 다시 부탁하라고 안내한다.";
            case CONNECTOR_NOT_FOUND -> "그 서비스를 지금은 쓸 수 없다.";
            case AGENT_LIMIT_REACHED -> "에이전트를 더 만들 수 없다. 쓰지 않는 에이전트를 지운 뒤 다시 부탁하라고 안내한다.";
            default -> "link 의 화면에서 다시 시도하라고 안내한다.";
        };
        return "붙이지 못했다. " + reason;
    }


    private static Map<String, Object> changed(String screen) {
        return result(FAILED, "그사이 연결 상태가 바뀌어 붙이지 못했다. connector_list 로 지금 상태를 다시 확인하고, 그래도 안 되면 link 의 화면을 안내한다.", screen);
    }


    private static Map<String, Object> result(String status, String message, String link) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("status", status);
        body.put("message", message);
        if (link != null) {
            body.put("link", link);
        }
        return body;
    }


    /** 그 붙임을 지금 쓸 수 있는지 본다. 반영을 기다리거나 다시 시작해야 하면 거짓이다. */
    private static boolean ready(BoundAgentSummary binding) {
        return binding.status() == BindingStatus.READY && !binding.restartRequired();
    }
}
