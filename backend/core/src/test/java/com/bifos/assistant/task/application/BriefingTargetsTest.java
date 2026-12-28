package com.bifos.assistant.task.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentService;
import com.bifos.assistant.agent.application.PrimaryAgents;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.connector.briefing.application.BriefingConnections;
import com.bifos.assistant.connector.briefing.application.dto.BoundConnection;
import com.bifos.assistant.connector.connection.domain.ConnectorConnection;
import com.bifos.assistant.hermes.application.port.HermesConnectorClient;
import com.bifos.assistant.proactive.check.application.HeldChecks;
import com.bifos.assistant.proactive.check.application.ProactiveCheckService;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext;
import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Stop;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.task.application.port.EvaluationBriefingNews;
import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.task.config.BriefingResumeProperties;
import com.bifos.assistant.task.domain.Task;
import com.bifos.assistant.task.domain.type.TaskKind;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import com.bifos.assistant.task.infra.BriefingItems;
import com.bifos.assistant.task.infra.repository.TaskRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

/** 평가 가상 소식이 있는 아침 브리핑은 쌓인 멈춘 일을 넣지 않고, 소식이 없는 사용자는 브리핑 입력에 넣는다. */
class BriefingTargetsTest {

    private static final Instant NOW = Instant.parse("2026-12-09T00:00:00Z");

    private final PrimaryAgents primaryAgents = mock(PrimaryAgents.class);
    private final AgentService agents = mock(AgentService.class);
    private final BriefingConnections connections = mock(BriefingConnections.class);
    private final HermesConnectorClient installs = mock(HermesConnectorClient.class);
    private final ProactiveCheckService proactiveChecks = mock(ProactiveCheckService.class);
    private final BriefingStops briefingStops = mock(BriefingStops.class);
    private final HeldChecks heldChecks = mock(HeldChecks.class);
    @SuppressWarnings("unchecked")
    private final LiveProperties<BriefingResumeProperties> resume = mock(LiveProperties.class);
    private final EvaluationBriefingNews evaluationNews = mock(EvaluationBriefingNews.class);
    private final CurrentUser owner = new CurrentUser(7L, "evaluation@quality.invalid", "평가", 1L, UserRole.MEMBER);
    private final TaskRepository tasks = mock(TaskRepository.class);
    private final BriefingItems items = mock(BriefingItems.class);
    private final BrowserAgentControl browserControl = mock(BrowserAgentControl.class);
    private final BriefingTargets targets = new BriefingTargets(primaryAgents, agents, connections, installs, proactiveChecks, briefingStops, heldChecks,
        tasks, items, evaluationNews, browserControl, resume, Clock.fixed(NOW, ZoneOffset.UTC));


    @BeforeEach
    void setUp() {
        Agent primary = mock(Agent.class);
        when(primary.id()).thenReturn(3L);
        when(primary.code()).thenReturn("primary");
        when(primary.hermesProfile()).thenReturn("profile");
        when(primaryAgents.of(owner)).thenReturn(Optional.of(primary));
        when(installs.readToolGuard("profile")).thenReturn(true);
        when(agents.readableBy(owner)).thenReturn(List.of());
        when(connections.candidates(owner.id())).thenReturn(List.of());
        when(connections.catalog()).thenReturn(Optional.empty());
        when(resume.current()).thenReturn(new BriefingResumeProperties(true, Duration.ofDays(7)));
        when(proactiveChecks.briefingRoomAvailable(owner)).thenReturn(true);
        when(briefingStops.collect(eq(owner), eq(NOW), eq(Duration.ofDays(7)))).thenReturn(List.of(stop()));
    }


    @Test
    @DisplayName("평가 가상 소식이 있으면 멈춘 일을 모으지 않고 소식만 넣어 브리핑을 연다")
    void skipsStopsWhenEvaluationNewsIsReady() {
        when(evaluationNews.lines(owner.id())).thenReturn(List.of("다음 주 토요일 낮 12시에 가족 모임이 있다"));

        assertThat(targets.start(owner, (checkId, conversationId) -> true, reason -> {
            throw new IllegalStateException(reason.name());
        }, resetsAt -> {
        })).isTrue();

        verify(briefingStops, never()).collect(any(), any(), any());
        ArgumentCaptor<BriefingContext> context = ArgumentCaptor.forClass(BriefingContext.class);
        verify(proactiveChecks).startBriefing(eq(owner), eq("primary"), eq(List.of()), context.capture(), eq(false), any());
        assertThat(context.getValue().stops()).isEmpty();
        assertThat(context.getValue().lines()).singleElement().satisfies(lines -> assertThat(lines.lines()).isNotEmpty());
    }


    @Test
    @DisplayName("가상 소식이 없는 사용자는 멈춘 일을 모아 브리핑 입력에 넣는다")
    void keepsStopsWhenThereIsNoEvaluationNews() {
        when(evaluationNews.lines(owner.id())).thenReturn(List.of());

        assertThat(targets.start(owner, (checkId, conversationId) -> true, reason -> {
            throw new IllegalStateException(reason.name());
        }, resetsAt -> {
        })).isTrue();

        ArgumentCaptor<BriefingContext> context = ArgumentCaptor.forClass(BriefingContext.class);
        verify(proactiveChecks).startBriefing(eq(owner), eq("primary"), eq(List.of()), context.capture(), eq(false), any());
        assertThat(context.getValue().stops()).extracting(Stop::id).containsExactly("r1");
    }


    @Test
    @DisplayName("연결이 기본 비서에만 붙어 있으면 맡길 곳 없이 비서가 직접 읽는 브리핑을 연다")
    void startsWithoutDelegatesWhenOnlyPrimaryHasConnections() {
        when(briefingStops.collect(eq(owner), eq(NOW), eq(Duration.ofDays(7)))).thenReturn(List.of());
        when(connections.candidates(owner.id())).thenReturn(
            List.of(new BoundConnection(ConnectorConnection.pending(owner.id(), "demo-mail", NOW), List.of(3L))));

        assertThat(targets.start(owner, (checkId, conversationId) -> true, reason -> {
            throw new IllegalStateException(reason.name());
        }, resetsAt -> {
        })).isTrue();

        verify(proactiveChecks).startBriefing(eq(owner), eq("primary"), eq(List.of()), any(), eq(false), any());
    }


    @Test
    @DisplayName("평가 표시가 있는 브리핑 작업이면 살펴보기를 평가로 연다. 하루 한도에서 빠진다")
    void opensEvaluationBriefingAsEvaluation() {
        Task briefing = mock(Task.class);
        when(briefing.evaluation()).thenReturn(true);
        when(tasks.findFirstByOwnerUserIdAndKind(owner.id(), TaskKind.BRIEFING)).thenReturn(Optional.of(briefing));

        assertThat(targets.start(owner, (checkId, conversationId) -> true, reason -> {
            throw new IllegalStateException(reason.name());
        }, resetsAt -> {
        })).isTrue();

        verify(proactiveChecks).startBriefing(eq(owner), eq("primary"), eq(List.of()), any(), eq(true), any());
    }


    private static Stop stop() {
        return new Stop("r1", "보험 서류", "승인", NOW, true, List.of("approval"), "approval", 4L, "insurance");
    }
}
