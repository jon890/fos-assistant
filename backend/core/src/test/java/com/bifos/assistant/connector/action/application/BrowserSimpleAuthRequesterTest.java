package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.browser.application.BrowserHumanHold;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.login.application.SimpleAuthScreens;
import com.bifos.assistant.browser.simpleauth.application.SimpleAuthEntryPress;
import com.bifos.assistant.browser.simpleauth.application.SimpleAuths;
import com.bifos.assistant.browser.simpleauth.application.dto.SimpleAuthEntryOutcome;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthRequest;
import com.bifos.assistant.browser.login.application.dto.SimpleAuthVerdict;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import com.bifos.assistant.mcp.application.port.SimpleAuthRequests;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.orchestration.application.SessionOwnerResolver;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 간편인증 카드 요청이 판정에 따라 줄을 적거나 원격 화면으로 넘기는지 본다(docs/features/connectors/chat-service-connection/design.md 의 「PR8 간편인증 카드」,
 * 「PR8 본인 정보 저장」). 줄 적기는 대역이다.
 */
@DisplayName("간편인증 카드 요청")
class BrowserSimpleAuthRequesterTest {

    private static final CurrentUser USER = new CurrentUser(7L, "u@example.com", "u", 1L, UserRole.MEMBER);
    private static final String TAB = "STUCK1";
    private static final SimpleAuthRequest REQUEST = new SimpleAuthRequest(List.of("e1"), List.of(new SimpleAuthRequest.Field("e2", "name")), "e3", null);
    private static final SimpleAuthPlan PLAN = new SimpleAuthPlan("auth.example.com", List.of(new SimpleAuthPlan.Target("sig-app", "가짜톡")),
        List.of(new SimpleAuthPlan.Field("name", new SimpleAuthPlan.Target("sig-name", "이름"), List.of())), new SimpleAuthPlan.Target("sig-submit", "인증 요청"),
        null);

    private final ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final ConversationNotices conversations = mock(ConversationNotices.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final SimpleAuthScreens screens = mock(SimpleAuthScreens.class);
    private final SimpleAuthEntryPress entryPress = mock(SimpleAuthEntryPress.class);
    private final SimpleAuths auths = mock(SimpleAuths.class);
    private final BrowserLoginRequests logins = mock(BrowserLoginRequests.class);
    private final AgentExecution origin = mock(AgentExecution.class);
    private final SessionOwnerResolver owners = mock(SessionOwnerResolver.class);
    private final UUID handoff = UUID.randomUUID();
    private final BrowserSimpleAuthRequester requester = new BrowserSimpleAuthRequester(actions, executions, conversations,
        Clock.systemUTC(), transactions, mock(ConnectorActionBodies.class), screens, entryPress, auths, logins, owners,
        new HandoffOpenings(actions, mock(NotificationService.class), conversations, mock(BrowserHumanHold.class), mock(ApplicationEventPublisher.class)));


    @BeforeEach
    void setUp() {
        when(executions.findById(99L)).thenReturn(Optional.of(origin));
        when(origin.conversationId()).thenReturn(10L);
        when(actions.findByDedupeKey(anyString())).thenReturn(Optional.empty());
        ConnectorAction written = mock(ConnectorAction.class);
        when(written.publicId()).thenReturn(handoff);
        when(transactions.execute(any())).thenReturn(written);
        when(screens.judge(7L, TAB, REQUEST)).thenReturn(new SimpleAuthVerdict(SimpleAuthVerdict.Kind.CARD, PLAN, "example.com"));
    }


    @Test
    @DisplayName("사람이 연 대화에서 저장한 본인 정보로 요청했으면 알림 줄을 남기고 승인 기다림을 알린다")
    void requestsWithSavedIdentityInAttendedRun() {
        when(auths.auto(7L, handoff, "example.com", PLAN, TAB, 99L)).thenReturn(true);

        assertThat(requester.request(USER, 99L, TAB, REQUEST, null)).isEqualTo(SimpleAuthRequests.APPROVAL);

        verify(conversations).post(eq(10L), contains("간편인증을 요청했어요"));
    }


    @Test
    @DisplayName("저장한 본인 정보가 없으면 카드만 띄우고 알림 줄을 남기지 않는다")
    void showsCardWithoutSavedIdentity() {
        assertThat(requester.request(USER, 99L, TAB, REQUEST, null)).isEqualTo(SimpleAuthRequests.REQUESTED);

        verify(conversations, never()).post(any(), anyString());
    }


    @Test
    @DisplayName("루트가 사람이 없는 실행이면 자기 줄에 표시가 없는 자식 실행이 불러도 저장한 본인 정보를 꺼내지 않고 카드만 남긴다")
    void doesNotOpenSavedIdentityInUnattendedTree() {
        when(origin.unattended()).thenReturn(false);
        when(owners.unattendedTree(origin)).thenReturn(true);

        assertThat(requester.request(USER, 99L, TAB, REQUEST, null)).isEqualTo(SimpleAuthRequests.REQUESTED);

        verify(auths, never()).auto(any(), any(), any(), any(), any(), any());
    }


    private static final List<Object> IDENTITY = List.of("doc", List.of("e9", "link", "간편인증", true));


    @Test
    @DisplayName("로그인 방식 고르기 화면처럼 칸이 아직 없어 여는 항목만 적었으면 확인한 신원으로 그 항목을 누르게 하고, 새 칸이 나오면 카드 없이 다시 읽으라고 답한다")
    void opensEntryWhenOnlyEntryIsGiven() {
        when(entryPress.open(7L, TAB, "e9", IDENTITY)).thenReturn(SimpleAuthEntryOutcome.OPENED);

        assertThat(requester.openEntry(USER, 99L, TAB, "e9", IDENTITY, null)).isEqualTo(SimpleAuthRequests.ENTRY_OPENED);

        verify(screens, never()).judge(any(), any(), any());
        verify(transactions, never()).execute(any());
        verify(logins, never()).requestLogin(any(), any(), any(), any());
    }


    @Test
    @DisplayName("새 칸이 나오지 않았거나, 승인 주소나 새 창을 막았거나, 끊는 장치를 켜지 못했거나, 이미 누른 탭이면 다시 누르지 않고 원격 화면의 로그인 카드로 넘긴다")
    void handsOverToRemoteScreenWhenEntryDidNotOpenFields() {
        when(logins.requestLogin(USER, 99L, TAB, null)).thenReturn(BrowserLoginRequests.REQUESTED);

        for (SimpleAuthEntryOutcome outcome : List.of(SimpleAuthEntryOutcome.NO_FIELDS, SimpleAuthEntryOutcome.LEFT, SimpleAuthEntryOutcome.UNGUARDED,
            SimpleAuthEntryOutcome.ALREADY)) {
            when(entryPress.open(7L, TAB, "e9", IDENTITY)).thenReturn(outcome);
            assertThat(requester.openEntry(USER, 99L, TAB, "e9", IDENTITY, null)).isEqualTo(SimpleAuthRequests.REMOTE);
        }
        when(entryPress.open(7L, TAB, "e9", IDENTITY)).thenReturn(SimpleAuthEntryOutcome.INVALID);
        assertThat(requester.openEntry(USER, 99L, TAB, "e9", IDENTITY, null)).isEqualTo(SimpleAuthRequests.INVALID);

        verify(transactions, never()).execute(any());
    }


    @Test
    @DisplayName("같은 실행과 탭의 간편인증 카드가 이미 열려 있으면 여는 항목을 누르지 않고 그 카드를 가리킨다")
    void doesNotPressEntryWhenCardIsOpen() {
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.handoff()).thenReturn(mock(ActionHandoff.class));
        when(actions.findByDedupeKey(anyString())).thenReturn(Optional.of(action));

        assertThat(requester.openEntry(USER, 99L, TAB, "e9", IDENTITY, null)).isEqualTo(SimpleAuthRequests.REQUESTED);

        verify(entryPress, never()).open(any(), any(), any(), any());
    }


    @Test
    @DisplayName("이 도구가 그 탭에서 여는 항목을 눌렀고 카드 요청이 여는 항목을 적지 않았으면, 새 인증 탭에서 같은 화면을 만들도록 누른 항목을 넣어 저장한 정보로 요청한다")
    void usesPressedEntryForAuthTab() {
        SimpleAuthPlan.Target pressed = new SimpleAuthPlan.Target("sig-entry", "간편인증");
        SimpleAuthPlan withEntry = new SimpleAuthPlan(PLAN.host(), PLAN.apps(), PLAN.fields(), PLAN.submit(), pressed);
        when(entryPress.pressedEntry(7L, TAB, "auth.example.com")).thenReturn(Optional.of(pressed));
        when(auths.auto(7L, handoff, "example.com", withEntry, TAB, 99L)).thenReturn(true);

        assertThat(requester.request(USER, 99L, TAB, REQUEST, null)).isEqualTo(SimpleAuthRequests.APPROVAL);
    }


    @Test
    @DisplayName("화면에 카드가 받지 못하는 칸이 있으면 줄을 적지 않고 원격 화면의 로그인 카드로 넘긴다")
    void handsOverToRemoteScreen() {
        when(screens.judge(7L, TAB, REQUEST)).thenReturn(SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.REMOTE, "example.com"));
        when(logins.requestLogin(USER, 99L, TAB, "안내")).thenReturn(BrowserLoginRequests.REQUESTED);

        assertThat(requester.request(USER, 99L, TAB, REQUEST, "안내")).isEqualTo(SimpleAuthRequests.REMOTE);

        verify(transactions, never()).execute(any());
    }


    @Test
    @DisplayName("요소가 맞지 않거나 공개 https 화면이 아니면 줄을 적지 않는다")
    void writesNothingForInvalidOrBlocked() {
        when(screens.judge(7L, TAB, REQUEST)).thenReturn(SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.INVALID, "example.com"));
        assertThat(requester.request(USER, 99L, TAB, REQUEST, null)).isEqualTo(SimpleAuthRequests.INVALID);
        when(screens.judge(7L, TAB, REQUEST)).thenReturn(SimpleAuthVerdict.of(SimpleAuthVerdict.Kind.BLOCKED, ""));
        assertThat(requester.request(USER, 99L, TAB, REQUEST, null)).isEqualTo(SimpleAuthRequests.BLOCKED);

        verify(transactions, never()).execute(any());
        verify(logins, never()).requestLogin(any(), any(), any(), any());
    }


    @Test
    @DisplayName("같은 실행과 탭으로 이미 띄운 카드가 열려 있으면 화면을 다시 판정하지 않고 그 카드를 가리킨다")
    void pointsToOpenCard() {
        ConnectorAction existing = mock(ConnectorAction.class);
        when(existing.handoff()).thenReturn(mock(ActionHandoff.class));
        when(actions.findByDedupeKey(anyString())).thenReturn(Optional.of(existing));

        assertThat(requester.request(USER, 99L, TAB, REQUEST, null)).isEqualTo(SimpleAuthRequests.REQUESTED);

        verify(screens, never()).judge(any(), any(), any());
    }
}
