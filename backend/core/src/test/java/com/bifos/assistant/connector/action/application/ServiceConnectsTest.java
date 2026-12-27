package com.bifos.assistant.connector.action.application;

import com.bifos.assistant.connector.action.application.port.YieldedLoginCards;
import com.bifos.assistant.mcp.application.port.BrowserLoginRequests;
import static com.bifos.assistant.browser.domain.BrowserKeys.browser;
import com.bifos.assistant.connector.site.application.ServiceConnectTabs;
import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.clearInvocations;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.browser.application.BrowserLeftTabs;
import com.bifos.assistant.browser.application.BrowserTabControl;
import com.bifos.assistant.browser.login.application.LoginPages;
import com.bifos.assistant.browser.login.application.dto.LoginPage;
import com.bifos.assistant.browser.login.application.dto.LoginScreenCheck;
import com.bifos.assistant.browser.login.domain.type.ScreenVerdict;
import com.bifos.assistant.chat.turn.application.ConversationNotices;
import com.bifos.assistant.connector.action.domain.ActionHandoff;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.action.domain.ControlPlaneActions;
import com.bifos.assistant.connector.action.domain.ServiceConnectArgs;
import com.bifos.assistant.connector.action.infra.ConnectorActionBodies;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.mcp.application.dto.SiteOwner;
import com.bifos.assistant.mcp.application.port.ConnectorSiteOwners;
import com.bifos.assistant.mcp.application.port.ServiceConnectRequests;
import com.bifos.assistant.notification.application.NotificationService;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import com.bifos.assistant.browser.domain.CdpTarget;
import com.bifos.assistant.mcp.application.dto.LoginCardResult;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.BiFunction;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.ParameterizedTest;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.transaction.TransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;

/** 대화의 사이트 연결 차례다(docs/features/connectors/chat-service-connection/design.md 의 「PR2 연결 도구」 전반 1~4). */
class ServiceConnectsTest {

    private static final CurrentUser OWNER = new CurrentUser(7L, "dad@example.com", "아빠", 1L, UserRole.MEMBER);
    private static final String URL = "https://timetreeapp.com/signin";
    private static final BiFunction<String, String, Optional<String>> NO_CODE = (tab, site) -> Optional.empty();
    private final AgentExecutionRepository executions = mock(AgentExecutionRepository.class);
    private final ConnectorActionRepository actions = mock(ConnectorActionRepository.class);
    private final ConnectorActionBodies bodies = mock(ConnectorActionBodies.class);
    private final BrowserTabControl tabs = mock(BrowserTabControl.class);
    private final BrowserLeftTabs leftTabs = mock(BrowserLeftTabs.class);
    private final LoginPages pages = mock(LoginPages.class);
    private final ConnectorSiteOwners owners = mock(ConnectorSiteOwners.class);
    private final ServiceConnectTabs connectTabs = mock(ServiceConnectTabs.class);
    private final BrowserLoginRequester requester = mock(BrowserLoginRequester.class);
    private final ConversationNotices conversations = mock(ConversationNotices.class);
    private final TransactionTemplate transactions = mock(TransactionTemplate.class);
    private final ServiceConnects connects = new ServiceConnects(executions, actions, bodies, tabs, leftTabs, pages, owners, connectTabs, requester,
        mock(ConnectorActionSignals.class), conversations, transactions,
        Clock.fixed(Instant.parse("2026-12-03T00:00:00Z"), ZoneOffset.UTC),
        new HandoffOpenings(actions, mock(ConnectorActionSignals.class), mock(NotificationService.class), conversations), mock(YieldedLoginCards.class));
    private AgentExecution origin;


    @BeforeEach
    @SuppressWarnings("unchecked")
    void setUp() {
        origin = mock(AgentExecution.class);
        when(origin.id()).thenReturn(31L);
        when(origin.userId()).thenReturn(OWNER.id());
        when(origin.conversationId()).thenReturn(40L);
        when(origin.subtaskId()).thenReturn(null);
        when(origin.treeRootId()).thenReturn(30L);
        // 첫 판단은 따로 정하지 않으면 로그인 화면이 아니다
        when(pages.screen(any(), any(), any(), any(), anyBoolean())).thenReturn(new LoginScreenCheck(ScreenVerdict.NOT_LOGIN, "", true, ""));
        when(executions.findById(31L)).thenReturn(Optional.of(origin));
        when(owners.owner(eq(OWNER), anyString())).thenReturn(Optional.empty());
        when(actions.findOpenHandoffsOfTool(7L, ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.SERVICE_CONNECT)).thenReturn(List.of());
        when(tabs.navigate(browser(7L, "turn:30"), URL, true)).thenReturn(Optional.of(new CdpTarget("T1", "", URL)));
        when(transactions.execute(any())).thenAnswer(call -> ((TransactionCallback<Object>)call.getArgument(0)).doInTransaction(
            mock(TransactionStatus.class)));
    }


    @Test
    @DisplayName("사이트를 바꿀지 고르는 중이면 연결 상태와 선택 카드 번호를 나눠 돌려주고, 화면에 뜬 코드는 주지 않는다")
    void siteChoiceIsNotLoginHandoff() {
        UUID card = UUID.randomUUID();
        when(pages.settle(browser(7L, "turn:30"), "T1")).thenReturn(Optional.of(new LoginPage(URL, "timetreeapp.com")));
        when(pages.screen(browser(7L, "turn:30"), 31L, 30L, "T1", false)).thenReturn(new LoginScreenCheck(ScreenVerdict.LOGIN, URL, true, "timetreeapp.com"));
        when(requester.requestConnect(OWNER, origin, "T1", "timetreeapp.com", true, false)).thenReturn(new LoginCardResult("site_change_pending", card));

        assertThat(connects.connect(OWNER, 31L, URL, true, true, (tab, site) -> Optional.of("1364319"))).containsEntry("status", "site_change_pending")
            .containsEntry("cardId", card.toString()).doesNotContainKeys("handoff_id", "code");
    }


    @Test
    @DisplayName("연결하려는 사이트가 로그인을 막은 화면이면 연결 카드 요청에 막힘을 함께 넘긴다")
    void passesSiteBlockToCard() {
        when(pages.settle(browser(7L, "turn:30"), "T1")).thenReturn(Optional.of(new LoginPage(URL, "timetreeapp.com")));
        when(pages.screen(browser(7L, "turn:30"), 31L, 30L, "T1", false)).thenReturn(new LoginScreenCheck(ScreenVerdict.LOGIN, URL, true, "timetreeapp.com", true));
        when(requester.requestConnect(OWNER, origin, "T1", "timetreeapp.com", true, true))
            .thenReturn(new LoginCardResult(ServiceConnectRequests.LOGIN_REQUESTED, UUID.randomUUID()));

        assertThat(connects.connect(OWNER, 31L, URL, true, true, NO_CODE)).containsEntry("status", ServiceConnectRequests.LOGIN_REQUESTED);
    }


    @Test
    @DisplayName("로그인 화면이면 그 사이트와 then 으로 로그인 카드를 적고 탭과 사이트를 준다")
    void loginPageWritesCard() {
        UUID handoff = UUID.randomUUID();
        when(pages.settle(browser(7L, "turn:30"), "T1")).thenReturn(Optional.of(new LoginPage(URL, "timetreeapp.com")));
        when(pages.screen(browser(7L, "turn:30"), 31L, 30L, "T1", false)).thenReturn(new LoginScreenCheck(ScreenVerdict.LOGIN, URL, true, "timetreeapp.com"));
        when(requester.requestConnect(OWNER, origin, "T1", "timetreeapp.com", true, false))
            .thenReturn(new LoginCardResult(ServiceConnectRequests.LOGIN_REQUESTED, handoff));

        Map<String, Object> body = connects.connect(OWNER, 31L, URL, true, true, NO_CODE);

        assertThat(body).containsEntry("status", ServiceConnectRequests.LOGIN_REQUESTED).containsEntry("tab_id", "T1")
            .containsEntry("site", "timetreeapp.com").containsEntry("handoff_id", handoff.toString());
        verify(connectTabs, never()).remember(anyLong(), anyLong(), anyString(), anyString(), anyBoolean());
    }


    @Test
    @DisplayName("연결하려고 연 로그인 화면에 뜬 코드는 카드를 띄우기 전에 읽어 함께 준다. 저장한 로그인을 써 보라고 알릴 때는 주지 않는다")
    void loginPageReturnsShownCode() {
        when(pages.settle(browser(7L, "turn:30"), "T1")).thenReturn(Optional.of(new LoginPage(URL, "timetreeapp.com")));
        when(pages.screen(browser(7L, "turn:30"), 31L, 30L, "T1", false)).thenReturn(new LoginScreenCheck(ScreenVerdict.LOGIN, URL, true, "timetreeapp.com"));
        when(requester.requestConnect(OWNER, origin, "T1", "timetreeapp.com", true, false))
            .thenReturn(new LoginCardResult(ServiceConnectRequests.LOGIN_REQUESTED, UUID.randomUUID()), new LoginCardResult(BrowserLoginRequests.SAVED_LOGIN, null));
        BiFunction<String, String, Optional<String>> reader = (tab, site) -> {
            verify(requester, never()).requestConnect(any(), any(), anyString(), anyString(), anyBoolean(), anyBoolean());
            return Optional.of(tab + ":" + site);
        };

        assertThat(connects.connect(OWNER, 31L, URL, true, true, reader)).containsEntry("code", "T1:timetreeapp.com");
        assertThat(connects.connect(OWNER, 31L, URL, true, true, (tab, site) -> Optional.of("1364319")))
            .containsEntry("status", BrowserLoginRequests.SAVED_LOGIN).doesNotContainKey("code");
    }


    @ParameterizedTest
    @EnumSource(value = ScreenVerdict.class, names = {"FAILED", "LIMIT", "UNREADABLE"})
    @DisplayName("로그인 화면인지 판단하지 못했으면 로그인 화면이 아니라고 하지 않고, 카드 없이 판단 실패와 화면에 뜬 코드를 준다")
    void unjudgedScreenIsNotCalledNotLogin(ScreenVerdict verdict) {
        when(pages.settle(browser(7L, "turn:30"), "T1")).thenReturn(Optional.of(new LoginPage(URL, "timetreeapp.com")));
        when(pages.screen(browser(7L, "turn:30"), 31L, 30L, "T1", false)).thenReturn(new LoginScreenCheck(verdict, URL, true, "timetreeapp.com"));

        Map<String, Object> body = connects.connect(OWNER, 31L, URL, true, true, (tab, site) -> Optional.of("1364319"));

        assertThat(body).containsEntry("status", ServiceConnectRequests.SCREEN_UNJUDGED).containsEntry("tab_id", "T1").containsEntry("code", "1364319");
        assertThat(connects.connect(OWNER, 31L, URL, true, true, NO_CODE)).doesNotContainKey("code");
        verify(connectTabs, times(2)).remember(7L, 31L, "T1", "timetreeapp.com", true);
        verify(requester, never()).requestConnect(any(), any(), anyString(), anyString(), anyBoolean(), anyBoolean());
    }


    @Test
    @DisplayName("첫 판단이 로그인 화면이 아니라고 하면 줄 없이 탭을 남기고 연결 탭으로 기억한다")
    void notLoginPageRemembersTab() {
        when(pages.screen(browser(7L, "turn:30"), 31L, 30L, "T1", false)).thenReturn(new LoginScreenCheck(ScreenVerdict.NOT_LOGIN, URL, true, "timetreeapp.com"));
        when(pages.settle(browser(7L, "turn:30"), "T1")).thenReturn(Optional.of(new LoginPage("https://timetreeapp.com/", "timetreeapp.com")));

        Map<String, Object> body = connects.connect(OWNER, 31L, URL, false, true, NO_CODE);

        assertThat(body).containsEntry("status", ServiceConnectRequests.NOT_LOGIN_PAGE).containsEntry("tab_id", "T1");
        verify(connectTabs).remember(7L, 31L, "T1", "timetreeapp.com", false);
        verify(requester, never()).requestConnect(any(), any(), anyString(), anyString(), anyBoolean(), anyBoolean());
    }


    @Test
    @DisplayName("공개 HTTP 화면이 로그인 화면으로 판정돼도 로그인 카드를 열지 않고 지원하지 않는 주소로 답한다")
    void httpLoginPageDoesNotOpenCard() {
        String http = URL.replace("https://", "http://");
        when(pages.settle(browser(7L, "turn:30"), "T1")).thenReturn(Optional.of(new LoginPage(http, "timetreeapp.com")));
        when(pages.screen(browser(7L, "turn:30"), 31L, 30L, "T1", false)).thenReturn(new LoginScreenCheck(ScreenVerdict.LOGIN, http, false, "timetreeapp.com"));

        assertThat(connects.connect(OWNER, 31L, URL, false, true, NO_CODE)).containsEntry("status", ServiceConnectRequests.INVALID_URL)
            .containsEntry("tab_id", "T1");
        verify(requester, never()).requestConnect(any(), any(), anyString(), anyString(), anyBoolean(), anyBoolean());
    }


    @Test
    @DisplayName("옮겨 간 주소를 플러그인이 맡으면 탭을 닫고 그 플러그인의 연결 카드이고, 공개 웹이 아닌 주소면 invalid_url 이며, 판정하지 못하면 닫고 unavailable 이다")
    void movedAddressIsCheckedAgain() {
        when(pages.settle(browser(7L, "turn:30"), "T1")).thenReturn(Optional.of(new LoginPage("https://mail.google.com/", "mail.google.com")));
        SiteOwner gmail = new SiteOwner("gmail", "Gmail", false, "/connections/gmail");
        when(owners.owner(OWNER, "https://mail.google.com/")).thenReturn(Optional.of(gmail));
        when(owners.byId(OWNER, "gmail")).thenReturn(Optional.of(gmail));
        when(actions.saveAndFlush(any())).thenAnswer(call -> {
            ConnectorAction saved = call.getArgument(0);
            ReflectionTestUtils.setField(saved, "publicId", UUID.randomUUID());
            return saved;
        });
        assertThat(connects.connect(OWNER, 31L, URL, false, true, NO_CODE)).containsEntry("status", ServiceConnectRequests.CONNECTION_REQUESTED)
            .containsEntry("connector", "gmail");

        when(pages.settle(browser(7L, "turn:30"), "T1")).thenReturn(Optional.of(new LoginPage("https://office.internal/", "office.internal")));
        assertThat(connects.connect(OWNER, 31L, URL, false, true, NO_CODE)).containsEntry("status", ServiceConnectRequests.INVALID_URL);

        when(pages.settle(browser(7L, "turn:30"), "T1")).thenReturn(Optional.of(new LoginPage("https://other.example/", "other.example")));
        when(owners.owner(OWNER, "https://other.example/")).thenThrow(new IllegalStateException("catalog"));
        assertThat(connects.connect(OWNER, 31L, URL, false, true, NO_CODE)).containsEntry("status", ServiceConnectRequests.UNAVAILABLE);

        // 공개 웹이 아닌 주소로 옮겨 간 탭도 닫히도록 일반 닫기가 아니라 연 쪽이 회수하는 길로 닫는다
        verify(leftTabs, times(3)).close(eq(browser(7L, "turn:30")), eq("T1"), any());
        verify(requester, never()).requestConnect(any(), any(), anyString(), anyString(), anyBoolean(), anyBoolean());
    }


    @Test
    @DisplayName("번호로 청하면 연결이 없는 플러그인의 연결 칸 카드를 한 줄 적고 번호와 이름을 준다")
    void pluginCardIsWritten() {
        when(owners.byId(OWNER, "gmail")).thenReturn(Optional.of(new SiteOwner("gmail", "Gmail", false, "/connections/gmail")));
        when(actions.saveAndFlush(any())).thenAnswer(call -> {
            ConnectorAction saved = call.getArgument(0);
            ReflectionTestUtils.setField(saved, "publicId", UUID.randomUUID());
            return saved;
        });

        Map<String, Object> body = connects.connectPlugin(OWNER, 31L, "gmail", true);

        assertThat(body).containsEntry("status", ServiceConnectRequests.CONNECTION_REQUESTED).containsEntry("connector", "gmail")
            .containsEntry("title", "Gmail").containsKey("handoff_id");
        ArgumentCaptor<ConnectorAction> written = ArgumentCaptor.forClass(ConnectorAction.class);
        verify(actions).saveAndFlush(written.capture());
        assertThat(written.getValue().handoff().need()).isEqualTo(HandoffNeed.CONNECTION);
        assertThat(written.getValue().handoff().tab()).isNull();
        verify(bodies).sealArgs(written.getValue(), ServiceConnectArgs.plugin("gmail", true).json());
        verify(tabs, never()).navigate(any(), anyString(), anyBoolean());
    }


    @Test
    @DisplayName("이미 연결돼 있으면 카드 없이 알림 줄만 남긴다")
    void connectedPluginHasNoCard() {
        when(owners.byId(OWNER, "gmail")).thenReturn(Optional.of(new SiteOwner("gmail", "Gmail", true, "/connections/gmail")));

        Map<String, Object> body = connects.connectPlugin(OWNER, 31L, "gmail", false);

        assertThat(body).containsEntry("status", ServiceConnectRequests.ALREADY_CONNECTED).containsEntry("title", "Gmail");
        verify(conversations).post(40L, "「Gmail」 은 이미 연결돼 있어요.");
        verify(actions, never()).saveAndFlush(any());
    }


    @Test
    @DisplayName("카탈로그에 없는 번호는 unknown_connector 이고 줄을 적지 않는다")
    void unknownPluginIsRefused() {
        when(owners.byId(OWNER, "nope")).thenReturn(Optional.empty());

        assertThat(connects.connectPlugin(OWNER, 31L, "nope", false)).containsEntry("status", ServiceConnectRequests.UNKNOWN_CONNECTOR);
        verify(actions, never()).saveAndFlush(any());
    }


    @Test
    @DisplayName("같은 플러그인의 열린 카드가 있으면 새 줄 없이 다시 펼치고 then 은 참으로만 바꾼다")
    void openPluginCardIsReused() {
        UUID id = UUID.randomUUID();
        ConnectorAction open = card(id, ServiceConnectArgs.plugin("gmail", false));
        when(owners.byId(OWNER, "gmail")).thenReturn(Optional.of(new SiteOwner("gmail", "Gmail", false, "/connections/gmail")));
        when(actions.findOpenHandoffsOfTool(7L, ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.SERVICE_CONNECT)).thenReturn(List.of(open));
        when(actions.findByPublicIdForUpdate(id)).thenReturn(Optional.of(open));

        Map<String, Object> body = connects.connectPlugin(OWNER, 31L, "gmail", true);

        assertThat(body).containsEntry("status", ServiceConnectRequests.CONNECTION_REQUESTED).containsEntry("handoff_id", id.toString())
            .containsEntry("reused", true);
        verify(bodies).sealArgs(open, ServiceConnectArgs.plugin("gmail", true).json());
        verify(actions, never()).saveAndFlush(argThat(row -> row != open));
    }


    @Test
    @DisplayName("공개 웹이 아닌 주소는 탭을 열지 않는다")
    void nonPublicAddressDoesNotOpen() {
        assertThat(connects.connect(OWNER, 31L, "https://office.internal/", false, true, NO_CODE)).containsEntry("status", ServiceConnectRequests.INVALID_URL);
        verify(tabs, never()).navigate(any(), anyString(), anyBoolean());
    }


    @Test
    @DisplayName("같은 사이트의 열린 카드가 있으면 새 탭 없이 그 카드를 다시 펼치고 then 은 참으로만 바꾼다")
    void openCardIsReused() {
        UUID id = UUID.randomUUID();
        ConnectorAction open = card(id, new ServiceConnectArgs("timetreeapp.com", false));
        when(actions.findOpenHandoffsOfTool(7L, ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.SERVICE_CONNECT)).thenReturn(List.of(open));
        when(actions.findByPublicIdForUpdate(id)).thenReturn(Optional.of(open));

        Map<String, Object> body = connects.connect(OWNER, 31L, URL, true, true, NO_CODE);

        assertThat(body).containsEntry("status", ServiceConnectRequests.LOGIN_REQUESTED).containsEntry("handoff_id", id.toString())
            .containsEntry("reused", true);
        verify(tabs, never()).navigate(any(), anyString(), anyBoolean());
        verify(actions).replaceArgsHash(99L, Sha256.hex(new ServiceConnectArgs("timetreeapp.com", true).json()));
        verify(bodies).sealArgs(open, new ServiceConnectArgs("timetreeapp.com", true).json());
        verify(actions).touchHandoff(eq(99L), any());

        clearInvocations(bodies, open);
        when(open.argsJson()).thenReturn(new ServiceConnectArgs("timetreeapp.com", true).json());
        connects.connect(OWNER, 31L, URL, false, true, NO_CODE);
        verify(bodies, never()).sealArgs(any(), anyString());
    }


    @Test
    @DisplayName("찾은 카드를 잠그고 보니 그사이 닫혔으면 다시 쓰지 않고 새로 연다")
    void closedWhileLockingOpensNew() {
        UUID id = UUID.randomUUID();
        ConnectorAction found = card(id, new ServiceConnectArgs("timetreeapp.com", false));
        ConnectorAction locked = card(id, new ServiceConnectArgs("timetreeapp.com", false));
        ActionHandoff closed = mock(ActionHandoff.class);
        when(closed.closedAt()).thenReturn(Instant.parse("2026-12-03T00:01:00Z"));
        when(locked.handoff()).thenReturn(closed);
        when(actions.findOpenHandoffsOfTool(7L, ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.SERVICE_CONNECT)).thenReturn(List.of(found));
        when(actions.findByPublicIdForUpdate(id)).thenReturn(Optional.of(locked));
        when(pages.settle(browser(7L, "turn:30"), "T1")).thenReturn(Optional.of(new LoginPage("https://timetreeapp.com/", "timetreeapp.com")));

        assertThat(connects.connect(OWNER, 31L, URL, false, true, NO_CODE)).containsEntry("status", ServiceConnectRequests.NOT_LOGIN_PAGE);
        verify(tabs).navigate(browser(7L, "turn:30"), URL, true);
        verify(actions, never()).touchHandoff(anyLong(), any());
    }


    @Test
    @DisplayName("다른 대화에 남은 같은 사이트 카드는 지금 대화에 보이지 않으므로 다시 쓰지 않고 새로 연다")
    void otherConversationCardIsNotReused() {
        ConnectorAction elsewhere = card(UUID.randomUUID(), new ServiceConnectArgs("timetreeapp.com", false));
        when(elsewhere.conversationId()).thenReturn(41L);
        when(actions.findOpenHandoffsOfTool(7L, ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.SERVICE_CONNECT)).thenReturn(List.of(elsewhere));
        when(pages.settle(browser(7L, "turn:30"), "T1")).thenReturn(Optional.of(new LoginPage("https://timetreeapp.com/", "timetreeapp.com")));

        assertThat(connects.connect(OWNER, 31L, URL, false, true, NO_CODE)).containsEntry("status", ServiceConnectRequests.NOT_LOGIN_PAGE);
        verify(tabs).navigate(browser(7L, "turn:30"), URL, true);
    }


    @Test
    @DisplayName("다른 하위 작업이 연 같은 사이트 카드는 다시 펼치지 않고 자기 탭을 새로 연다")
    void otherSubtaskSiteCardIsNotReused() {
        ConnectorAction open = card(UUID.randomUUID(), new ServiceConnectArgs("timetreeapp.com", false));
        AgentExecution cardOrigin = mock(AgentExecution.class);
        when(cardOrigin.subtaskId()).thenReturn(5L);
        when(open.originExecutionId()).thenReturn(30L);
        when(executions.findById(30L)).thenReturn(Optional.of(cardOrigin));
        when(origin.subtaskId()).thenReturn(6L);
        when(actions.findOpenHandoffsOfTool(7L, ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.SERVICE_CONNECT)).thenReturn(List.of(open));
        when(pages.settle(any(), eq("T1"))).thenReturn(Optional.of(new LoginPage("https://timetreeapp.com/", "timetreeapp.com")));
        when(tabs.navigate(any(), eq(URL), eq(true))).thenReturn(Optional.of(new CdpTarget("T1", "", URL)));

        assertThat(connects.connect(OWNER, 31L, URL, true, true, NO_CODE)).doesNotContainKey("reused");
        verify(tabs).navigate(any(), eq(URL), eq(true));
        verify(actions, never()).touchHandoff(anyLong(), any());
    }


    @Test
    @DisplayName("비서가 연결하면 하위 작업이 연 같은 사이트 카드도 새 탭 없이 다시 펼친다")
    void assistantReusesSubtaskSiteCard() {
        UUID id = UUID.randomUUID();
        ConnectorAction open = card(id, new ServiceConnectArgs("timetreeapp.com", true));
        AgentExecution cardOrigin = mock(AgentExecution.class);
        when(cardOrigin.subtaskId()).thenReturn(5L);
        when(open.originExecutionId()).thenReturn(30L);
        when(executions.findById(30L)).thenReturn(Optional.of(cardOrigin));
        when(actions.findOpenHandoffsOfTool(7L, ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.SERVICE_CONNECT)).thenReturn(List.of(open));
        when(actions.findByPublicIdForUpdate(id)).thenReturn(Optional.of(open));

        assertThat(connects.connect(OWNER, 31L, URL, false, true, NO_CODE)).containsEntry("handoff_id", id.toString()).containsEntry("reused", true);
        verify(tabs, never()).navigate(any(), anyString(), anyBoolean());
    }


    @Test
    @DisplayName("다른 하위 작업이 연 같은 플러그인 카드는 다시 펼치지 않고 자기 카드를 새로 적는다")
    void otherSubtaskPluginCardIsNotReused() {
        UUID id = UUID.randomUUID();
        ConnectorAction open = card(id, ServiceConnectArgs.plugin("gmail", false));
        AgentExecution cardOrigin = mock(AgentExecution.class);
        when(cardOrigin.subtaskId()).thenReturn(5L);
        when(open.originExecutionId()).thenReturn(30L);
        when(executions.findById(30L)).thenReturn(Optional.of(cardOrigin));
        when(origin.subtaskId()).thenReturn(6L);
        when(owners.byId(OWNER, "gmail")).thenReturn(Optional.of(new SiteOwner("gmail", "Gmail", false, "/connections/gmail")));
        when(actions.findOpenHandoffsOfTool(7L, ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.SERVICE_CONNECT)).thenReturn(List.of(open));
        when(actions.saveAndFlush(any())).thenAnswer(call -> {
            ConnectorAction saved = call.getArgument(0);
            ReflectionTestUtils.setField(saved, "publicId", UUID.randomUUID());
            return saved;
        });

        Map<String, Object> body = connects.connectPlugin(OWNER, 31L, "gmail", false);

        assertThat(body).containsEntry("status", ServiceConnectRequests.CONNECTION_REQUESTED).doesNotContainKey("reused");
        assertThat(body.get("handoff_id")).isNotEqualTo(id.toString());
        verify(actions).saveAndFlush(argThat(row -> row != open));
    }


    @Test
    @DisplayName("같은 하위 작업이 연 같은 플러그인 카드는 다시 펼친다")
    void sameSubtaskPluginCardIsReused() {
        UUID id = UUID.randomUUID();
        ConnectorAction open = card(id, ServiceConnectArgs.plugin("gmail", false));
        AgentExecution cardOrigin = mock(AgentExecution.class);
        when(cardOrigin.subtaskId()).thenReturn(5L);
        when(open.originExecutionId()).thenReturn(30L);
        when(executions.findById(30L)).thenReturn(Optional.of(cardOrigin));
        when(origin.subtaskId()).thenReturn(5L);
        when(owners.byId(OWNER, "gmail")).thenReturn(Optional.of(new SiteOwner("gmail", "Gmail", false, "/connections/gmail")));
        when(actions.findOpenHandoffsOfTool(7L, ControlPlaneActions.CONNECTOR_ID, ControlPlaneActions.SERVICE_CONNECT)).thenReturn(List.of(open));
        when(actions.findByPublicIdForUpdate(id)).thenReturn(Optional.of(open));

        assertThat(connects.connectPlugin(OWNER, 31L, "gmail", false)).containsEntry("handoff_id", id.toString()).containsEntry("reused", true);
    }


    @Test
    @DisplayName("브라우저가 꺼져 있고 켜지 않았으면 browser_stopped 다")
    void stoppedBrowser() {
        when(tabs.navigate(browser(7L, "turn:30"), URL, false)).thenReturn(Optional.empty());
        assertThat(connects.connect(OWNER, 31L, URL, false, false, NO_CODE)).containsEntry("status", ServiceConnectRequests.BROWSER_STOPPED);
    }


    private static ConnectorAction card(UUID id, ServiceConnectArgs args) {
        ConnectorAction action = mock(ConnectorAction.class);
        when(action.publicId()).thenReturn(id);
        when(action.id()).thenReturn(99L);
        when(action.conversationId()).thenReturn(40L);
        when(action.handoff()).thenReturn(ActionHandoff.open(HandoffNeed.LOGIN, "T0", Instant.parse("2026-12-03T00:00:00Z")));
        when(action.connectorId()).thenReturn(ControlPlaneActions.CONNECTOR_ID);
        when(action.toolName()).thenReturn(ControlPlaneActions.SERVICE_CONNECT);
        when(action.hermesTool()).thenReturn(ControlPlaneActions.hermesTool(ControlPlaneActions.SERVICE_CONNECT));
        when(action.argsJson()).thenReturn(args.json());
        return action;
    }
}
