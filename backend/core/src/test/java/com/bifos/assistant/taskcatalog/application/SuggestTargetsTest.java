package com.bifos.assistant.taskcatalog.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.connector.briefing.application.BriefingConnections;
import com.bifos.assistant.connector.briefing.application.dto.BoundConnection;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.hermes.domain.ConnectorAppearance;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Delegate;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.taskcatalog.application.dto.SuggestTargetPick;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 비서 제안 실행이 직접 읽을 서비스와 맡길 곳을 가르는지 본다. 값은 합성이다. */
class SuggestTargetsTest {
    private static final CurrentUser OWNER = new CurrentUser(7L, "member@example.com", "사용자", 1L, UserRole.MEMBER);

    private final PrimaryAgents primaryAgents = mock(PrimaryAgents.class);
    private final AgentService agents = mock(AgentService.class);
    private final BriefingConnections connections = mock(BriefingConnections.class);
    private final HermesConnectorClient installs = mock(HermesConnectorClient.class);
    private final SuggestTargets targets = new SuggestTargets(primaryAgents, agents, connections, installs);


    @BeforeEach
    void setUp() {
        Agent primary = agent(3L, "primary");
        Agent specialist = agent(4L, "specialist");
        when(primaryAgents.of(OWNER)).thenReturn(Optional.of(primary));
        when(agents.readableBy(OWNER)).thenReturn(List.of(primary, specialist));
        ConnectorManifest mail = manifest("demo-mail", "검사용 메일", true);
        ConnectorManifest career = manifest("demo-career", "검사용 커리어", true);
        ConnectorManifest lab = manifest("demo-lab", "검사용 실험", false);
        when(connections.catalog()).thenReturn(Optional.of(Map.of("demo-mail", mail, "demo-career", career, "demo-lab", lab)));
        List<BoundConnection> bound = List.of(bound("demo-mail", 3L), bound("demo-career", 4L), bound("demo-lab", 3L));
        when(connections.targets(OWNER.id())).thenReturn(bound);
    }


    @Test
    @DisplayName("기본 비서에 붙은 안정 단계 서비스는 직접 읽고, 다른 에이전트에 붙은 서비스는 맡길 곳이 된다")
    void splitsServicesBetweenPrimaryAndDelegates() {
        SuggestTargetPick pick = targets.of(OWNER).orElseThrow();

        assertThat(pick.services()).containsExactly("검사용 메일");
        assertThat(pick.delegates()).extracting(Delegate::code).containsExactly("specialist");
    }


    @Test
    @DisplayName("카탈로그를 읽지 못하면 직접 읽을 서비스와 맡길 곳이 없다")
    void hasNoServicesWithoutCatalog() {
        when(connections.catalog()).thenReturn(Optional.empty());

        SuggestTargetPick pick = targets.of(OWNER).orElseThrow();

        assertThat(pick.services()).isEmpty();
        assertThat(pick.delegates()).isEmpty();
    }


    private Agent agent(Long id, String code) {
        Agent agent = mock(Agent.class);
        when(agent.id()).thenReturn(id);
        when(agent.code()).thenReturn(code);
        when(agent.ownerUserId()).thenReturn(OWNER.id());
        when(agent.hermesProfile()).thenReturn(code);
        when(installs.readToolGuard(code)).thenReturn(true);
        return agent;
    }


    private static ConnectorManifest manifest(String id, String title, boolean stable) {
        ConnectorAppearance appearance = mock(ConnectorAppearance.class);
        when(appearance.stable()).thenReturn(stable);
        ConnectorManifest manifest = mock(ConnectorManifest.class);
        when(manifest.id()).thenReturn(id);
        when(manifest.title()).thenReturn(title);
        when(manifest.appearance()).thenReturn(appearance);
        return manifest;
    }


    private static BoundConnection bound(String connectorId, Long agentId) {
        return new BoundConnection(ConnectorConnection.pending(OWNER.id(), connectorId, Instant.EPOCH), List.of(agentId));
    }
}
