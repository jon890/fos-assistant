package com.bifos.assistant.connector;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;

import com.bifos.assistant.connector.connection.application.dto.ScheduledWriteTool;
import com.bifos.assistant.hermes.domain.ConnectorScheduledWrite;
import com.bifos.assistant.agent.application.port.AgentConnectorBindings;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.connector.connection.domain.ConnectorBinding;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.connector.connection.infra.ConnectorBindingRepository;
import com.bifos.assistant.connector.connection.infra.ConnectorConnectionRepository;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.connector.connection.application.ConnectorBindingLookup;
import com.bifos.assistant.connector.connection.application.ConnectorCatalogCache;
import com.bifos.assistant.hermes.domain.ConnectorManifest;
import com.bifos.assistant.hermes.domain.ConnectorTool;
import java.util.List;
import org.springframework.test.util.ReflectionTestUtils;
import static org.mockito.Mockito.when;

import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.time.Instant;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;

/** 붙은 연결의 서버 이름과 도구 이름 앞부분을 바인딩 행으로만 읽는지 본다. 대시보드는 대역이고 불리지 않아야 한다. */
@BackendIntegrationTest
class ConnectorBindingLookupTest {
    private static final Instant NOW = Instant.parse("2026-10-01T00:00:00Z");

    @Autowired
    AgentConnectorBindings lookup;

    @Autowired
    ConnectorBindingRepository bindings;

    @Autowired
    ConnectorConnectionRepository connections;

    @Autowired
    AgentRepository agents;

    @Autowired
    AppUserRepository users;

    @Autowired
    HermesConnectorClient connector;

    @Autowired
    ConnectorBindingLookup bindingLookup;

    @Autowired
    ConnectorCatalogCache catalogCache;


    @AfterEach
    void tearDown() {
        bindings.deleteAll();
        connections.deleteAll();
        agents.deleteAll();
        users.deleteAll();
    }


    @Test
    @DisplayName("붙은 연결의 서버 이름과 등록 이름 앞부분을 바인딩 행으로 만들고 카탈로그를 부르지 않는다")
    void readsServersAndPrefixesFromBindingRowsWithoutCatalog() {
        AppUser owner = user();
        Agent agent = agent(owner);
        bind(agent, connection(owner, "demo-notes"), "demo-notes");
        bind(agent, connection(owner, "demo-mail"), "mail");

        assertThat(lookup.hasBindings(agent.id())).isTrue();
        assertThat(lookup.connectorServers(agent.id())).containsExactly("demo-notes", "mail");
        // 서버 이름의 - 는 Hermes 등록 이름에서 _ 로 바뀐다.
        assertThat(lookup.connectorToolPrefixes(agent.id())).containsExactly("mcp__demo_notes__", "mcp__mail__");
        verifyNoInteractions(connector);
    }


    @Test
    @DisplayName("붙은 연결이 없으면 비어 있고, 이름을 모르는 옛 바인딩은 있다고만 답한다")
    void returnsEmptyWithoutBindingsAndSkipsUnnamedLegacyBinding() {
        AppUser owner = user();
        Agent plain = agent(owner);
        Agent legacy = agent(owner);
        bind(legacy, connection(owner, "demo-notes"), null);

        assertThat(lookup.hasBindings(plain.id())).isFalse();
        assertThat(lookup.connectorServers(plain.id())).isEmpty();
        assertThat(lookup.hasBindings(legacy.id())).isTrue();
        assertThat(lookup.connectorServers(legacy.id())).isEmpty();
        assertThat(lookup.connectorToolPrefixes(legacy.id())).isEmpty();
        verifyNoInteractions(connector);
    }


    @Test
    @DisplayName("등록 이름이 잘리는 긴 서버 이름의 앞부분은 Hermes 가 남기는 55자까지다")
    void cutsPrefixOfLongServerNameAtKeptLength() {
        AppUser owner = user();
        Agent agent = agent(owner);
        String server = "s".repeat(60);
        bind(agent, connection(owner, "demo-long"), server);

        assertThat(lookup.connectorToolPrefixes(agent.id())).containsExactly(("mcp__" + server).substring(0, 55));
    }


    @Test
    @DisplayName("준비된 연결과 바인딩으로 붙은 플러그인이 읽기가 아닌 도구를 선언했을 때만 쓰기 도구가 붙었다고 답한다")
    void answersWhetherWriteToolIsBound() {
        when(connector.readCatalog()).thenReturn(List.of(
            manifest("demo-read", new ConnectorTool("list", "READ", "none", null, null)),
            manifest("demo-write", new ConnectorTool("list", "READ", "none", null, null), new ConnectorTool("save", "WRITE", "required", "저장", null))));
        ReflectionTestUtils.setField(catalogCache, "readAt", null);
        AppUser owner = user();
        Agent readOnly = agent(owner);
        bindReady(readOnly, connection(owner, "demo-read"));
        Agent writer = agent(owner);
        bindReady(writer, connection(owner, "demo-write"));
        AppUser other = user();
        Agent pending = agent(other);
        bind(pending, connection(other, "demo-write"), "demo-write");

        assertThat(bindingLookup.bindsWriteTool(readOnly.id())).as("읽기 도구만 선언한 플러그인").isFalse();
        assertThat(bindingLookup.bindsWriteTool(writer.id())).isTrue();
        assertThat(bindingLookup.bindsWriteTool(pending.id())).as("준비되지 않은 바인딩").isFalse();
    }


    @Test
    @DisplayName("예약 작업에 연 도구는 준비된 연결이 되돌릴 수 있다고 선언한 쓰기만 등록 이름과 요약으로 준다")
    void listsToolsOpenedForScheduledTasks() {
        var opened = new ConnectorScheduledWrite("subjects", "ids", "restore");
        when(connector.readCatalog()).thenReturn(List.of(manifest("demo-mail",
            new ConnectorTool("list", "READ", "none", null, null),
            new ConnectorTool("restore", "WRITE", "none", "되살리기", null),
            openedTool("trash", "WRITE", false, opened),
            openedTool("send", "WRITE", true, opened),
            openedTool("purge", "DESTRUCTIVE", false, opened))));
        ReflectionTestUtils.setField(catalogCache, "readAt", null);
        AppUser owner = user();
        Agent ready = agent(owner);
        bindReady(ready, connection(owner, "demo-mail"));
        AppUser other = user();
        Agent pending = agent(other);
        bind(pending, connection(other, "demo-mail"), "demo-mail");

        assertThat(bindingLookup.scheduledWriteTools(ready.id()))
            .containsExactly(new ScheduledWriteTool("mcp__demo_mail__trash", "휴지통으로 옮기기", "메일을 휴지통으로 옮긴다"));
        assertThat(bindingLookup.scheduledWriteTools(pending.id())).isEmpty();
    }


    private static ConnectorTool openedTool(String name, String risk, boolean outbound, ConnectorScheduledWrite opened) {
        return new ConnectorTool(name, risk, "DESTRUCTIVE".equals(risk) ? "always" : "required", "휴지통으로 옮기기", null, List.of(), "긴 설명", null, "메일을 휴지통으로 옮긴다", outbound, null,
            false, false, false, false, List.of(), opened);
    }


    @Test
    @DisplayName("제거한 플러그인도 설정 저장에 필요한 바인딩 서버 이름은 남기고 실행 카탈로그에서는 뺀다")
    void keepsRemovedConnectorServerForProfileWrites() {
        AppUser owner = user();
        Agent agent = agent(owner);
        bindReady(agent, connection(owner, "naver-blog"));
        when(connector.readCatalog()).thenReturn(List.of(
            manifest("naver-blog", new ConnectorTool("save_draft", "WRITE", "required", "임시저장", null))));
        ReflectionTestUtils.setField(catalogCache, "readAt", null);

        assertThat(lookup.connectorServers(agent.id())).containsExactly("naver-blog");
        assertThat(lookup.connectorToolPrefixes(agent.id())).containsExactly("mcp__naver_blog__");
        assertThat(bindingLookup.bindsWriteTool(agent.id())).isFalse();
    }


    private void bindReady(Agent agent, ConnectorConnection connection) {
        connection.ready(NOW);
        connections.save(connection);
        ConnectorBinding binding = ConnectorBinding.pending(agent, connection, connection.connectorId(), NOW);
        binding.ready(NOW);
        bindings.save(binding);
    }


    private static ConnectorManifest manifest(String id, ConnectorTool... tools) {
        return new ConnectorManifest(id, id, "", List.of(), "list", id, 2, List.of(tools), List.of(), null, false, false, null, null, null);
    }


    private void bind(Agent agent, ConnectorConnection connection, String server) {
        bindings.save(ConnectorBinding.pending(agent, connection, server, NOW));
    }


    private ConnectorConnection connection(AppUser owner, String connectorId) {
        return connections.save(ConnectorConnection.pending(owner.id(), connectorId, NOW));
    }


    private Agent agent(AppUser owner) {
        String code = "lookup-" + UUID.randomUUID().toString().substring(0, 12);
        Agent agent = Agent.of(
            code,
            code,
            code,
            "http://agent-runtime.test/p/" + code,
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            owner.id());
        return agents.save(agent);
    }


    private AppUser user() {
        String suffix = UUID.randomUUID().toString();
        return users.save(AppUser.of("lookup-" + suffix + "@example.com", suffix, 1L, UserRole.MEMBER));
    }
}
