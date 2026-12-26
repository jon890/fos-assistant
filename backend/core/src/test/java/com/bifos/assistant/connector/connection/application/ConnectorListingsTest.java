package com.bifos.assistant.connector.connection.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.mcp.tool.connector.application.dto.ConnectorListItem;
import com.bifos.assistant.mcp.tool.connector.application.dto.ConnectorListItem.Attachment;
import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.connector.connection.application.dto.ConnectionAttachment;
import com.bifos.assistant.connector.connection.application.dto.BoundAgentSummary;
import com.bifos.assistant.connector.connection.application.dto.ConnectorSummary;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.hermes.domain.ConnectorAppearance;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** {@code connector_list} 의 항목 모양과 붙은 상태, 링크를 확인한다(스펙 service-concepts REQ5, single-chat-ui DECISION54). */
class ConnectorListingsTest {

    private static final CurrentUser OWNER = new CurrentUser(1L, "owner@example.com", "owner", 10L, UserRole.MEMBER);
    private static final Long AGENT_ID = 7L;
    private static final String CODE = "my-agent";

    private final ConnectorConnectionService connections = mock(ConnectorConnectionService.class);
    private final AgentService agents = mock(AgentService.class);
    private final PrimaryAgents primaryAgents = mock(PrimaryAgents.class);
    private final ConnectionAttachments attachments = mock(ConnectionAttachments.class);
    private final ConnectorListings listings = new ConnectorListings(connections, agents, primaryAgents, attachments);


    @Test
    @DisplayName("붙은 연결의 상태를 나누고 쓸 수 없는 항목을 빼며, 링크에는 에이전트 번호를 붙이지 않는다")
    void ownPrivateAgentGetsAgentLinkAndBindingStates() {
        agent(AgentVisibility.PRIVATE, OWNER.id());
        when(connections.catalog(OWNER)).thenReturn(List.of(
            summary("calendar", ConnectionStatus.READY, true, List.of(bound(CODE, BindingStatus.READY, false))),
            summary("mail", ConnectionStatus.READY, true, List.of(bound(CODE, BindingStatus.READY, true))),
            summary("blog", ConnectionStatus.PENDING, true, List.of(bound("other", BindingStatus.READY, false))),
            summary("gone", ConnectionStatus.READY, false, List.of())));

        List<ConnectorListItem> items = listings.list(OWNER, AGENT_ID);

        assertThat(items).extracting(item -> item.id()).containsExactly("calendar", "mail", "blog");
        assertThat(items.get(0)).returns(true, ConnectorListItem::connected).returns(Attachment.READY, ConnectorListItem::thisAgent)
            .returns("/connections/calendar", ConnectorListItem::link).returns(null, ConnectorListItem::reason).returns(null, ConnectorListItem::readyInMinutes);
        assertThat(items.get(1)).returns(Attachment.PENDING, ConnectorListItem::thisAgent);
        assertThat(items.get(2)).returns(false, ConnectorListItem::connected).returns(Attachment.NONE, ConnectorListItem::thisAgent);
    }


    @Test
    @DisplayName("그룹 공개 에이전트와 남의 에이전트도 같은 링크를 받는다")
    void groupAgentAndOthersAgentGetPlainLink() {
        agent(AgentVisibility.GROUP, OWNER.id());
        when(connections.catalog(OWNER)).thenReturn(List.of(summary("calendar", ConnectionStatus.DISCONNECTED, true, List.of())));
        assertThat(listings.list(OWNER, AGENT_ID).getFirst()).returns("/connections/calendar", ConnectorListItem::link);

        agent(AgentVisibility.PRIVATE, 99L);
        assertThat(listings.list(OWNER, AGENT_ID).getFirst()).returns("/connections/calendar", ConnectorListItem::link);
    }


    @Test
    @DisplayName("에이전트를 찾지 못하면 안 붙음 상태를 준다")
    void unknownAgentGetsPlainLinkAndNoBinding() {
        when(agents.findById(AGENT_ID)).thenReturn(Optional.empty());
        when(connections.catalog(OWNER)).thenReturn(List.of(
            summary("calendar", ConnectionStatus.READY, true, List.of(bound(CODE, BindingStatus.READY, false)))));

        assertThat(listings.list(OWNER, AGENT_ID).getFirst())
            .returns("/connections/calendar", ConnectorListItem::link)
            .returns(Attachment.NONE, ConnectorListItem::thisAgent);
    }


    @Test
    @DisplayName("기본 비서에 아직 붙지 않은 연결은 기다리는 중이고, 다시 붙이기를 멈췄으면 까닭과 함께 멈춤으로 준다")
    void primaryWaitsUntilRetriesStop() {
        primary();
        ConnectorSummary missing = summary("calendar", ConnectionStatus.READY, true, List.of());
        when(connections.catalog(OWNER)).thenReturn(List.of(missing,
            summary("mail", ConnectionStatus.READY, true, List.of(retrying(CODE)))));

        assertThat(listings.list(OWNER, AGENT_ID)).allSatisfy(item -> assertThat(item)
            .returns(Attachment.PENDING, ConnectorListItem::thisAgent).returns(null, ConnectorListItem::reason));

        when(connections.catalog(OWNER)).thenReturn(List.of(missing,
            summary("mail", ConnectionStatus.READY, true, List.of(stalled(CODE)))));
        when(attachments.stopped(OWNER, "calendar"))
            .thenReturn(Optional.of(ConnectionAttachment.failed(ErrorCode.AGENT_SANDBOX_UNAVAILABLE.name())));
        when(attachments.stopped(OWNER, "mail"))
            .thenReturn(Optional.of(ConnectionAttachment.failed(ErrorCode.CONNECTOR_OPERATION_FAILED.name())));
        List<ConnectorListItem> items = listings.list(OWNER, AGENT_ID);
        assertThat(items).allSatisfy(item -> assertThat(item).returns(Attachment.STOPPED, ConnectorListItem::thisAgent));
        assertThat(items.get(0).reason()).contains("실행 공간");
        assertThat(items.get(1).reason()).contains("붙이지 못했다");
    }


    @Test
    @DisplayName("다시 붙이기를 멈춘 줄에 반영 실패 표시가 함께 있으면, 반영 실패가 아니라 마지막으로 붙이지 못한 까닭을 준다")
    void stoppedRetryTellsAttachReasonBeforeApplyFailure() {
        primary();
        when(connections.catalog(OWNER)).thenReturn(List.of(summary("calendar", ConnectionStatus.READY, true,
            List.of(new BoundAgentSummary(CODE, CODE, BindingStatus.PENDING, false, true, false, List.of(), true)))));

        when(attachments.stopped(OWNER, "calendar"))
            .thenReturn(Optional.of(ConnectionAttachment.failed(ErrorCode.AGENT_SANDBOX_UNAVAILABLE.name())));

        ConnectorListItem item = listings.list(OWNER, AGENT_ID).getFirst();

        assertThat(item).returns(Attachment.STOPPED, ConnectorListItem::thisAgent);
        assertThat(item.reason()).contains("실행 공간");
    }


    @Test
    @DisplayName("사용자가 직접 뗀 독립 기능은 멈춤이 아니라 안 붙음이고, 뗀 에이전트의 이름과 다시 붙이는 화면을 준다")
    void ownerDetachedShellPluginPointsToItsAgent() {
        primary();
        Agent detached = Agent.of("career-agent", "커리어 담당", "profile", "http://hermes.invalid", CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, OWNER.id());
        when(attachments.detachedByOwner(OWNER, "career")).thenReturn(Optional.of(detached));
        when(connections.catalog(OWNER)).thenReturn(List.of(shell("career", List.of())));

        ConnectorListItem item = listings.list(OWNER, AGENT_ID).getFirst();

        assertThat(item).returns(Attachment.NONE, ConnectorListItem::thisAgent).returns("/agents/career-agent", ConnectorListItem::link);
        assertThat(item.reason()).contains("커리어 담당", "직접 뗐다").doesNotContain("붙이지 못했다");
    }


    @Test
    @DisplayName("비서가 아닌 에이전트에는 저절로 붙지 않으므로 기다리는 중이라고 하지 않고, 설치가 끊긴 줄은 멈춤으로 준다")
    void otherAgentNeverWaitsForAutomaticAttach() {
        agent(AgentVisibility.PRIVATE, OWNER.id());
        when(connections.catalog(OWNER)).thenReturn(List.of(
            summary("calendar", ConnectionStatus.READY, true, List.of()),
            summary("mail", ConnectionStatus.READY, true, List.of(stalled(CODE)))));

        List<ConnectorListItem> items = listings.list(OWNER, AGENT_ID);

        assertThat(items.get(0)).returns(Attachment.NONE, ConnectorListItem::thisAgent);
        assertThat(items.get(1)).returns(Attachment.STOPPED, ConnectorListItem::thisAgent).doesNotReturn(null, ConnectorListItem::reason);
    }


    @Test
    @DisplayName("반영이 실패한 연결은 기다리는 중이 아니라 멈춤이고, 연결 값이 준비되지 않았으면 붙은 상태를 말하지 않는다")
    void failedApplyIsStoppedAndUnreadyConnectionIsNone() {
        primary();
        when(connections.catalog(OWNER)).thenReturn(List.of(
            summary("calendar", ConnectionStatus.READY, true, List.of(new BoundAgentSummary(CODE, CODE, BindingStatus.PENDING, false, true))),
            summary("mail", ConnectionStatus.PENDING, true, List.of(bound(CODE, BindingStatus.PENDING, false)))));

        List<ConnectorListItem> items = listings.list(OWNER, AGENT_ID);

        assertThat(items.get(0)).returns(Attachment.STOPPED, ConnectorListItem::thisAgent);
        assertThat(items.get(0).reason()).contains("관리자");
        assertThat(items.get(1)).returns(false, ConnectorListItem::connected).returns(Attachment.NONE, ConnectorListItem::thisAgent);
    }


    @Test
    @DisplayName("독립 기능이 자기 에이전트에 붙어 있으면 비서에는 안 붙음이고, 다시 붙지 못했으면 까닭과 함께 멈춤으로 준다")
    void shellPluginIsStoppedWhenItsAgentLostIt() {
        primary();
        when(attachments.stopped(OWNER, "limit"))
            .thenReturn(Optional.of(ConnectionAttachment.failed(ErrorCode.AGENT_LIMIT_REACHED.name())));
        when(connections.catalog(OWNER)).thenReturn(List.of(
            shell("held", List.of(bound("other", BindingStatus.READY, false))),
            shell("limit", List.of()),
            shell("broken", List.of(stalled("other")))));

        List<ConnectorListItem> items = listings.list(OWNER, AGENT_ID);

        assertThat(items.get(0)).returns(Attachment.NONE, ConnectorListItem::thisAgent).returns(null, ConnectorListItem::reason);
        assertThat(items.get(1)).returns(Attachment.STOPPED, ConnectorListItem::thisAgent);
        assertThat(items.get(1).reason()).contains("에이전트 수");
        assertThat(items.get(2)).returns(Attachment.STOPPED, ConnectorListItem::thisAgent).doesNotReturn(null, ConnectorListItem::reason);
    }


    @Test
    @DisplayName("하나에만 붙는 연결을 다른 에이전트가 쓰고 있으면 기다리라고 하지 않고 어느 에이전트인지 알린다")
    void singleBindingHeldElsewhereNamesHolder() {
        primary();
        when(connections.catalog(OWNER)).thenReturn(List.of(new ConnectorSummary("stock", "증권", "설명", ConnectorAppearance.NONE, List.of(),
            List.of(), ConnectionStatus.READY, true, List.of(bound("other", BindingStatus.READY, false)), false, true)));

        ConnectorListItem item = listings.list(OWNER, AGENT_ID).getFirst();

        assertThat(item).returns(Attachment.NONE, ConnectorListItem::thisAgent);
        assertThat(item.reason()).contains("other");
    }


    @Test
    @DisplayName("독립 기능이 자기 에이전트에서 준비하는 중이면 비서와 그 에이전트 모두 기다리는 중과 남은 분을 받는다")
    void preparingShellPluginTellsRemainingMinutes() {
        BoundAgentSummary other = new BoundAgentSummary("other", "예시 담당", BindingStatus.PENDING, false, false, false, List.of(), false, true, 3);
        BoundAgentSummary own = new BoundAgentSummary(CODE, CODE, BindingStatus.PENDING, false, false, false, List.of(), false, true, 2);
        primary();
        when(connections.catalog(OWNER)).thenReturn(List.of(shell("preparing", List.of(other)), summary("own", ConnectionStatus.READY, true, List.of(own))));

        List<ConnectorListItem> items = listings.list(OWNER, AGENT_ID);

        assertThat(items.get(0)).returns(true, ConnectorListItem::connected).returns(Attachment.PENDING, ConnectorListItem::thisAgent).returns(3, ConnectorListItem::readyInMinutes);
        assertThat(items.get(0).reason()).contains("예시 담당");
        assertThat(items.get(1)).returns(Attachment.PENDING, ConnectorListItem::thisAgent).returns(2, ConnectorListItem::readyInMinutes).returns(null, ConnectorListItem::reason);
    }


    private void primary() {
        agent(AgentVisibility.PRIVATE, OWNER.id());
        Optional<Agent> own = agents.findById(AGENT_ID);
        when(primaryAgents.of(OWNER)).thenReturn(own);
    }


    private void agent(AgentVisibility visibility, Long ownerUserId) {
        Agent agent = Agent.of(CODE, "내 에이전트", "profile", "http://hermes.invalid", CostMode.SUBSCRIPTION, CredentialScope.SHARED_HOUSEHOLD,
            visibility, ownerUserId);
        when(agents.findById(AGENT_ID)).thenReturn(Optional.of(agent));
    }


    private static ConnectorSummary summary(String id, ConnectionStatus status, boolean available, List<BoundAgentSummary> bindings) {
        return new ConnectorSummary(id, id + " 이름", "설명", ConnectorAppearance.NONE, List.of(), List.of(), status, available, bindings);
    }


    private static ConnectorSummary shell(String id, List<BoundAgentSummary> bindings) {
        return new ConnectorSummary(id, id, "설명", ConnectorAppearance.NONE, List.of(), List.of(), ConnectionStatus.READY, true, bindings,
            false, false, false, null, List.of(), null, true);
    }


    /** 첫 설치가 실패했지만 서버가 다시 할 예정인 줄이다. */
    private static BoundAgentSummary retrying(String code) {
        return new BoundAgentSummary(code, code, BindingStatus.PENDING, false, false, false, List.of(), false, true, null);
    }


    private static BoundAgentSummary stalled(String code) {
        return new BoundAgentSummary(code, code, BindingStatus.PENDING, false, false, false, List.of(), true);
    }


    private static BoundAgentSummary bound(String code, BindingStatus status, boolean restartRequired) {
        boolean preparing = status == BindingStatus.PENDING || restartRequired;
        return new BoundAgentSummary(code, code, status, restartRequired, false, false, List.of(), false, preparing, null);
    }
}
