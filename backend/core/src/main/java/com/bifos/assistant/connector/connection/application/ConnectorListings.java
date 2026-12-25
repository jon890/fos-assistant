package com.bifos.assistant.connector.connection.application;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.connector.connection.application.dto.BoundAgentSummary;
import com.bifos.assistant.connector.connection.application.dto.ConnectorSummary;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.mcp.tool.connector.application.port.ConnectorListing;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * {@code connector_list} 가 돌려줄 플러그인 목록을 연결 화면의 카탈로그에서 만든다(스펙 service-concepts REQ5, DECISION22).
 *
 * <p>설명, 입력 칸, 도구 목록, 다른 에이전트의 바인딩은 넣지 않는다. 카탈로그에서 빠진 내 연결(쓸 수 없는 항목)도 넣지 않는다.
 * 링크는 그 서비스의 연결 화면이고 에이전트 번호를 붙이지 않는다. 사용자가 직접 뗀 독립 기능만 다시 붙일 수 있는 에이전트 화면을 준다. 연결을 마치면 서버가 기본 비서에, 독립 기능이면 그 기능의 에이전트에 붙인다
 * (docs/features/connectors/connector/flow.md 의 「연결 뒤 붙이기」).
 *
 * <p>붙은 상태는 넷이다. 기다리면 쓸 수 있게 되는 것({@code pending})과 사람이 손대야 하는 것({@code stopped})을 나눠, 멈춘 연결을 두고 몇 분
 * 기다리라고 안내하지 않게 한다. 서버가 저절로 붙이는 곳은 기본 비서뿐이라 다른 에이전트의 안 붙은 연결은 {@code none} 이다.
 * 독립 기능이 자기 에이전트에서 준비하는 중이면 기본 비서에도 {@code pending} 과 그 에이전트를 주어, 맡기거나 다시 로그인을 시키지 않게 한다. 남은 시간을
 * 알면 {@code readyInMinutes} 로 준다.
 */
@Service
@RequiredArgsConstructor
public class ConnectorListings implements ConnectorListing {
    static final String NONE = "none";
    static final String READY = "ready";
    static final String PENDING = "pending";
    static final String STOPPED = "stopped";
    /** 붙인 설치의 자동 반영이 실패했고 더 시도하지 않을 때의 까닭이다. */
    private static final String APPLY_FAILED = "붙였지만 반영하지 못했다. 관리자가 확인해야 한다";
    private static final String NOT_ATTACHED = "서버가 이 연결을 에이전트에 붙이지 못했다";
    private static final String NOT_CONFIRMED = "에이전트에 붙어 있지만 지금 쓸 수 있는지 확인하지 못했다";

    private final ConnectorConnectionService connections;
    private final AgentService agents;
    private final PrimaryAgents primaryAgents;
    private final ConnectionAttachments attachments;


    /**
     * 붙은 상태와, 멈췄거나 붙을 수 없으면 그 까닭이다. 까닭이 없으면 null 이다.
     *
     * @param link 연결 화면 말고 다른 곳에서 풀어야 할 때의 화면 주소. 없으면 null
     * @param readyInMinutes 준비하는 중일 때 늦어도 준비되기까지 남은 분. 모르면 null
     */
    private record Standing(String state, String reason, String link, Integer readyInMinutes) {

        Standing(String state, String reason) {
            this(state, reason, null, null);
        }


        static Standing of(String state) {
            return new Standing(state, null, null, null);
        }
    }


    @Override
    public List<Map<String, Object>> list(CurrentUser user, Long agentId) {
        Optional<Agent> agent = agentId == null ? Optional.empty() : agents.findById(agentId);
        String agentCode = agent.map(Agent::code).orElse(null);
        boolean primary = agentCode != null && primaryAgents.of(user).map(Agent::code).filter(agentCode::equals).isPresent();
        return connections.catalog(user).stream()
            .filter(ConnectorSummary::available)
            .map(summary -> item(summary, standing(user, summary, agentCode, primary)))
            .toList();
    }


    private static Map<String, Object> item(ConnectorSummary summary, Standing standing) {
        Map<String, Object> item = new LinkedHashMap<>();
        item.put("id", summary.id());
        item.put("title", summary.title());
        item.put("connected", summary.myStatus() == ConnectionStatus.READY);
        item.put("thisAgent", standing.state());
        if (standing.reason() != null) {
            item.put("reason", standing.reason());
        }
        if (standing.readyInMinutes() != null) {
            item.put("readyInMinutes", standing.readyInMinutes());
        }
        item.put("link", standing.link() == null ? "/connections/" + summary.id() : standing.link());
        return item;
    }


    private Standing standing(CurrentUser user, ConnectorSummary summary, String agentCode, boolean primary) {
        if (agentCode == null || summary.myStatus() != ConnectionStatus.READY) {
            return Standing.of(NONE);
        }
        // 서버가 저절로 붙이고 다시 붙이는 자리는 기본 비서의 보통 플러그인뿐이다.
        boolean kept = primary && !summary.needsShell();
        Optional<BoundAgentSummary> own = summary.bindings().stream()
            .filter(binding -> Objects.equals(binding.agentCode(), agentCode)).findFirst();
        if (own.isPresent()) {
            return boundStanding(user, summary.id(), own.get(), kept);
        }
        if (!primary) {
            return Standing.of(NONE);
        }
        if (summary.needsShell()) {
            return ownAgentStanding(user, summary);
        }
        if (summary.singleBinding() && !summary.bindings().isEmpty()) {
            return new Standing(NONE, "에이전트 하나에만 붙는 서비스이고 지금 「" + summary.bindings().getFirst().agentName() + "」에 붙어 있다");
        }
        return waitingUnlessStopped(user, summary.id());
    }


    /** 이 에이전트에 붙은 줄의 상태다. 반영을 기다리는 줄은 아직 쓸 수 없고, 서버가 이어 가지 않는 줄은 멈춘 것이다. */
    private Standing boundStanding(CurrentUser user, String connectorId, BoundAgentSummary own, boolean kept) {
        if (own.status() == BindingStatus.READY && !own.restartRequired()) {
            return Standing.of(READY);
        }
        // 실패한 첫 설치를 다시 할 예정인 줄도 여기 든다. 그 판단은 연결 응답과 같이 ConnectorAttachRetries 가 한다.
        if (own.preparing()) {
            return new Standing(PENDING, null, null, own.readyInMinutes());
        }
        // 다시 붙이기를 멈춘 줄에는 반영 실패 표시도 있다. 마지막 까닭을 아는 이쪽을 먼저 본다.
        if (own.installStalled() && kept) {
            return new Standing(STOPPED, stoppedReason(user, connectorId).orElse(NOT_ATTACHED));
        }
        if (own.applyFailed()) {
            return new Standing(STOPPED, APPLY_FAILED);
        }
        return new Standing(STOPPED, own.installStalled() ? NOT_ATTACHED : NOT_CONFIRMED);
    }


    /** 독립 기능은 자기 에이전트가 쓴다. 그 에이전트에서 준비하는 중이면 아직 맡길 수 없으므로 준비하는 중으로 준다. 붙은 곳이 없거나 모두 멈췄으면 저절로 다시 붙지 않는다. 사용자가 직접 뗀 것은 멈춘 것이 아니다. */
    private Standing ownAgentStanding(CurrentUser user, ConnectorSummary summary) {
        if (summary.bindings().stream().anyMatch(binding -> binding.status() == BindingStatus.READY && !binding.restartRequired())) {
            return Standing.of(NONE);
        }
        Optional<BoundAgentSummary> preparing = summary.bindings().stream().filter(BoundAgentSummary::preparing).findFirst();
        if (preparing.isPresent()) {
            return new Standing(PENDING, "「" + preparing.get().agentName() + "」이 쓰는 연결이고 지금 준비하는 중이다. 준비되면 그 에이전트에게 맡길 수 있다",
                null, preparing.get().readyInMinutes());
        }
        if (summary.bindings().stream().anyMatch(BoundAgentSummary::applyFailed)) {
            return new Standing(STOPPED, APPLY_FAILED);
        }
        if (summary.bindings().isEmpty()) {
            Optional<Agent> detached = attachments.detachedByOwner(user, summary.id());
            if (detached.isPresent()) {
                return new Standing(NONE, "사용자가 「" + detached.get().name() + "」에서 직접 뗐다. 다시 쓰려면 그 에이전트 화면의 「이 에이전트가 쓰는 연결」에서 붙인다",
                    "/agents/" + detached.get().code(), null);
            }
        }
        boolean unconfirmed = summary.bindings().stream().anyMatch(binding -> !binding.installStalled());
        return new Standing(STOPPED, stoppedReason(user, summary.id()).orElse(unconfirmed ? NOT_CONFIRMED : NOT_ATTACHED));
    }


    private Standing waitingUnlessStopped(CurrentUser user, String connectorId) {
        return stoppedReason(user, connectorId).map(reason -> new Standing(STOPPED, reason)).orElseGet(() -> Standing.of(PENDING));
    }


    private Optional<String> stoppedReason(CurrentUser user, String connectorId) {
        return attachments.stopped(user, connectorId).map(stopped -> reasonText(stopped.reason()));
    }


    /** 오류 코드 이름을 모델이 사용자에게 옮길 수 있는 말로 바꾼다. 연결 화면이 같은 코드에 보이는 문구와 뜻이 같다. */
    private static String reasonText(String code) {
        if (ErrorCode.AGENT_SANDBOX_UNAVAILABLE.name().equals(code)) {
            return "에이전트의 격리된 실행 공간이 준비되지 않았다. 관리자가 준비해야 한다";
        }
        if (ErrorCode.CONNECTOR_PROFILE_NOT_READY.name().equals(code)) {
            return "에이전트가 아직 연결을 받을 준비가 되지 않았다. 관리자가 확인해야 한다";
        }
        if (ErrorCode.CONNECTOR_BIND_CONFLICT.name().equals(code) || ErrorCode.SKILL_NAME_TAKEN.name().equals(code)) {
            return "에이전트의 다른 연결이나 스킬과 이름이 겹친다";
        }
        if (ErrorCode.AGENT_LIMIT_REACHED.name().equals(code)) {
            return "만들 수 있는 에이전트 수를 다 써서 이 기능의 에이전트를 만들지 못했다";
        }
        return NOT_ATTACHED;
    }
}
