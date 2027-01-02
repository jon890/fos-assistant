package com.bifos.assistant.connector.handoff.presentation;

import static com.bifos.assistant.testsupport.TestCardBrowserKeys.cardKeys;
import com.bifos.assistant.browser.login.application.LoginSiteDisplays;
import com.bifos.assistant.browser.login.infra.repository.BrowserLoginSiteDisplayRepository;
import com.bifos.assistant.browser.login.infra.repository.BrowserSavedLoginRepository;
import com.bifos.assistant.connector.action.application.HandoffLoginDisplays;
import com.bifos.assistant.connector.action.infra.ConnectorActionRepository;
import com.bifos.assistant.browser.application.BrowserLeftTabs;
import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;
import static org.hamcrest.Matchers.hasKey;
import static org.hamcrest.Matchers.nullValue;

import com.bifos.assistant.agent.application.dto.AgentLabel;
import com.bifos.assistant.browser.login.application.dto.LoginApproval;
import com.bifos.assistant.browser.login.application.dto.LoginCardState;
import com.bifos.assistant.browser.login.domain.type.LoginStep;
import com.bifos.assistant.chat.artifact.application.ArtifactAutoVault;
import com.bifos.assistant.chat.artifact.application.dto.ArtifactAutoVaultStatus;
import com.bifos.assistant.chat.artifact.domain.type.AutoVaultState;
import com.bifos.assistant.chat.artifact.presentation.ArtifactVaultController;
import com.bifos.assistant.chat.conversation.application.ConversationAccess;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.connector.action.domain.type.HandoffNeed;
import com.bifos.assistant.connector.connection.domain.type.ConnectionActionSummary;
import com.bifos.assistant.connector.handoff.application.ConnectorHandoffs;
import com.bifos.assistant.connector.handoff.application.DelegatedAskAnswers;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskCards;
import com.bifos.assistant.connector.handoff.application.DelegatedTaskStop;
import com.bifos.assistant.connector.handoff.application.ElsewhereWaits;
import com.bifos.assistant.connector.handoff.application.HandoffButtons;
import com.bifos.assistant.connector.handoff.application.HandoffConnections;
import com.bifos.assistant.connector.handoff.application.HandoffLoginTurns;
import com.bifos.assistant.connector.handoff.application.HandoffLogins;
import com.bifos.assistant.connector.handoff.application.HandoffRelogins;
import com.bifos.assistant.connector.handoff.application.HandoffViewSites;
import com.bifos.assistant.connector.handoff.application.WorkSubtaskReads;
import com.bifos.assistant.connector.handoff.application.dto.ConnectionCardView;
import com.bifos.assistant.connector.handoff.application.dto.ConnectionStartView;
import com.bifos.assistant.connector.handoff.application.dto.DeliveryRef;
import com.bifos.assistant.connector.handoff.application.dto.ElsewhereWaiting;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseResult;
import com.bifos.assistant.connector.handoff.application.dto.HandoffCloseView;
import com.bifos.assistant.browser.simpleauth.application.SimpleAuths;
import com.bifos.assistant.connector.handoff.application.dto.ExpiredLoginView;
import com.bifos.assistant.connector.handoff.application.dto.HandoffView;
import com.bifos.assistant.connector.handoff.application.dto.LoginReopen;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineState;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskLineView;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskReportView;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskResultView;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardProgress;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardState;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardView;
import com.bifos.assistant.connector.handoff.application.dto.TaskCardsView;
import com.bifos.assistant.connector.handoff.application.dto.TaskStopResult;
import com.bifos.assistant.connector.handoff.application.dto.TaskStopView;
import com.bifos.assistant.connector.handoff.application.dto.WorkAskView;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.application.dto.AskClosedReason;
import com.bifos.assistant.orchestration.subtask.application.dto.AskState;
import com.bifos.assistant.orchestration.subtask.application.dto.DelegatedAskView;
import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskStopResult;
import com.bifos.assistant.orchestration.subtask.domain.AskContent;
import com.bifos.assistant.orchestration.subtask.domain.WorkPlan;
import com.bifos.assistant.orchestration.work.application.dto.WorkPlanView;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import com.bifos.assistant.usage.execution.application.dto.ConnectorToolName;
import com.bifos.assistant.usage.execution.application.dto.SubtaskStepView;
import com.bifos.assistant.usage.execution.application.dto.SubtaskStepsView;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * 대화 영역 작업 경로(맡긴 일 카드, 넘기기, 로그인 카드, 일의 하위 작업, 질문 답, 자동 보관 다시 시도)의 응답을 계약과 대조한다.
 *
 * <p>통합 테스트로는 모든 칸이 찬 카드와 칸이 빈 카드를 함께 만들기 어렵다. 서비스를 바꿔 끼워 두 모양을 모두 내고, 칸 이름, 필수 칸, null 을 계약이 받는지 본다.
 */
class WorkResponseContractTest {

    private static HandoffLoginDisplays loginDisplays() {
        HandoffLoginDisplays displays = mock(HandoffLoginDisplays.class);
        when(displays.decorate(any(), any(), any())).thenAnswer(call -> call.getArgument(2));
        return displays;
    }


    private static final UUID CONVERSATION = UUID.randomUUID();
    private static final UUID HANDOFF = UUID.randomUUID();
    private static final Instant NOW = Instant.parse("2026-12-09T00:00:00Z");
    private static final AgentLabel AGENT = new AgentLabel("shopper", "쇼핑", "cart", "BLUE");
    private static final CurrentUser USER = new CurrentUser(1L, "user@example.com", "사용자", 1L, UserRole.MEMBER);

    private final ConnectorHandoffs handoffs = mock(ConnectorHandoffs.class);
    private final HandoffButtons buttons = mock(HandoffButtons.class);
    private final HandoffLogins logins = mock(HandoffLogins.class);
    private final HandoffConnections connections = mock(HandoffConnections.class);
    private final HandoffRelogins relogins = mock(HandoffRelogins.class);
    private final DelegatedTaskCards tasks = mock(DelegatedTaskCards.class);
    private final DelegatedTaskStop stops = mock(DelegatedTaskStop.class);
    private final SubtaskScheduler subtasks = mock(SubtaskScheduler.class);
    private final ElsewhereWaits elsewhere = mock(ElsewhereWaits.class);
    private final ConversationAccess access = mock(ConversationAccess.class);
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final WorkSubtaskReads reads = mock(WorkSubtaskReads.class);
    private final DelegatedAskAnswers answers = mock(DelegatedAskAnswers.class);
    private final ArtifactAutoVault autoVault = mock(ArtifactAutoVault.class);
    private MockMvc mvc;


    @BeforeEach
    void setUp() {
        when(currentUser.require()).thenReturn(USER);
        when(access.requireOwnId(any(CurrentUser.class), any(UUID.class))).thenReturn(10L);
        Conversation conversation = mock(Conversation.class);
        when(conversation.id()).thenReturn(10L);
        when(access.requireOwn(any(CurrentUser.class), any(UUID.class))).thenReturn(conversation);
        mvc = MockMvcBuilders.standaloneSetup(
            new ConnectorHandoffController(handoffs, new HandoffViewSites(mock(BrowserLeftTabs.class), cardKeys(),
                new LoginSiteDisplays(mock(BrowserLoginSiteDisplayRepository.class), mock(BrowserSavedLoginRepository.class)), mock(HandoffLoginDisplays.class),
                mock(ConnectorActionRepository.class), mock(SimpleAuths.class)), buttons, logins, connections, relogins, tasks, stops, subtasks, elsewhere, access,
                currentUser, Clock.systemUTC(), loginDisplays(), mock(HandoffLoginTurns.class)),
            new WorkSubtaskController(reads, access, currentUser),
            new DelegatedAskController(answers, access, currentUser),
            new ArtifactVaultController(null, currentUser, access, autoVault, null, null))
            .setControllerAdvice(new GlobalExceptionHandler())
            .alwaysExpect(matchesContract("chat"))
            .build();
    }


    @Test
    @DisplayName("모든 칸이 찬 일 카드와 칸이 빈 맡긴 일 카드, 다른 대화의 기다림이 계약의 모양이다")
    void taskCardsMatchContract() throws Exception {
        when(tasks.cards(USER, 10L)).thenReturn(new TaskCardsView(List.of(fullWorkCard(), emptyDelegatedCard()), NOW, List.of(),
            List.of(new DeliveryRef(3L, "FAILED"))));
        when(elsewhere.of(any(CurrentUser.class), any(Conversation.class))).thenReturn(List.of(new ElsewhereWaiting(UUID.randomUUID(), "다른 대화", 1, 0)));

        mvc.perform(get("/api/v1/chat/conversations/{id}/tasks", CONVERSATION)).andExpect(status().isOk());
    }


    @Test
    @DisplayName("맡긴 일과 일, 하위 작업 그만두기는 카드가 있을 때와 아직 카드가 없을 때 모두 계약의 모양이다")
    void stopsMatchContract() throws Exception {
        when(stops.stop(USER, 10L, 5L)).thenReturn(new TaskStopView(TaskStopResult.STOPPED, emptyDelegatedCard()));
        when(subtasks.stopWork(1L, 10L, 7L)).thenReturn(SubtaskStopResult.ALREADY_ENDED);
        when(subtasks.stopSubtask(1L, 10L, 7L, 8L)).thenReturn(SubtaskStopResult.STOPPED);
        when(tasks.work(USER, 10L, 7L)).thenReturn(Optional.empty()).thenReturn(Optional.of(fullWorkCard()));

        mvc.perform(post("/api/v1/chat/conversations/{id}/tasks/{taskId}/stop", CONVERSATION, 5L)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/chat/conversations/{id}/works/{workId}/stop", CONVERSATION, 7L)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/chat/conversations/{id}/works/{workId}/subtasks/{subtaskId}/stop", CONVERSATION, 7L, 8L))
            .andExpect(status().isOk());
    }


    @Test
    @DisplayName("열린 넘기기 목록, 닫기, 연결 카드와 연결 시작이 계약의 모양이다")
    void handoffsMatchContract() throws Exception {
        when(handoffs.open(USER, 10L)).thenReturn(List.of(
            new HandoffView(HANDOFF, "shop", "쇼핑몰", HandoffNeed.PAYMENT, "TAB1", NOW, 10_000L, 12_000L, 3L, "결제를 확인해 주세요", null, null).withShowtime("극장 A 별관, 화요일 14:30 2관").asPaymentSent(),
            new HandoffView(UUID.randomUUID(), "shop", "shop", HandoffNeed.LOGIN, "TAB2", NOW, null, null, 3L, null, "인증 번호를 넣어 주세요", "네이버"),
            new HandoffView(UUID.randomUUID(), "shop", "쇼핑몰", HandoffNeed.UNEXPECTED_PAGE, "TAB3", NOW, null, null, 3L, null, null, null).asAuthUnconfirmed(),
            new HandoffView(UUID.randomUUID(), "shop", "shop", HandoffNeed.LOGIN, null, NOW, null, null, 3L, null, null, "네이버", "LOGIN_EXPIRED", null, false,
                LoginReopen.BLOCKED, null, false, null, false)));
        when(buttons.view(eq(USER), eq(10L), eq(HANDOFF), any())).thenReturn(new HandoffCloseView(HandoffCloseResult.RESUMED));
        when(connections.view(USER, 10L, HANDOFF)).thenReturn(
            new ConnectionCardView("shop", "쇼핑몰", "DISCONNECTED", false, true, new ConnectionCardView.OAuth("google", true, List.of("token")),
                List.of(new ConnectionCardView.Field("key", "키", "", true, true, null, false, null, null),
                    new ConnectionCardView.Field("id", "아이디", "설명", false, false, "^\\d+$", true, "https://example.com", "권한")),
                List.of("메모 남기기"), ConnectionActionSummary.DIRECT, true),
            new ConnectionCardView("gone", "gone", "DISCONNECTED", false, false, null, List.of(), List.of(), null, false));
        when(connections.start(USER, 10L, HANDOFF)).thenReturn(new ConnectionStartView("CONNECTED"));

        mvc.perform(get("/api/v1/chat/conversations/{id}/handoffs", CONVERSATION)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/chat/conversations/{id}/handoffs/{handoffId}/close", CONVERSATION, HANDOFF)
            .contentType(MediaType.APPLICATION_JSON).content("{\"outcome\":\"DONE\"}")).andExpect(status().isOk());
        mvc.perform(get("/api/v1/chat/conversations/{id}/handoffs/{handoffId}/connection", CONVERSATION, HANDOFF)).andExpect(status().isOk());
        mvc.perform(get("/api/v1/chat/conversations/{id}/handoffs/{handoffId}/connection", CONVERSATION, HANDOFF)).andExpect(status().isOk());
        mvc.perform(post("/api/v1/chat/conversations/{id}/handoffs/{handoffId}/connection/start", CONVERSATION, HANDOFF))
            .andExpect(status().isOk());
    }


    @Test
    @DisplayName("로그인 카드는 모든 칸이 찬 단계와 승인, 간편 로그인, 보안문자가 없는 단계 모두 계약의 모양이다")
    void loginCardsMatchContract() throws Exception {
        var full = new LoginCardState("shop.example", "쇼핑몰", LoginStep.CAPTCHA, List.of("username"), "안내", "TAB1",
            new LoginApproval(List.of("앱에서 승인"), 30, false, List.of(new LoginApproval.Action("a1a1a1a1", "다시 보내기", true, null), new LoginApproval.Action("b2b2b2b2", "다른 방법", false, "OTHER_METHOD"))),
            List.of(new LoginCardState.Choice("c1c1c1c1", "naver", "네이버로 로그인", "naver.com")), new LoginCardState.Provider("naver.com", "네이버", "naver"),
            new LoginCardState.Choice("c1c1c1c1", "naver", "네이버로 로그인", "naver.com"), LoginCardState.SECONDARY,
            List.of(new LoginCardState.CodeRequest("r1", "인증번호 받기", false)), "보안 질문", new LoginCardState.Captcha("data:image/png;base64,AA", null));
        var bare = new LoginCardState("shop.example", "쇼핑몰", LoginStep.DONE, List.of(), null, null);
        when(logins.view(USER, 10L, HANDOFF)).thenReturn(full, bare);
        when(logins.screen(USER, 10L, HANDOFF)).thenReturn(bare);
        when(logins.done(USER, 10L, HANDOFF)).thenReturn(bare);
        when(logins.retry(USER, 10L, HANDOFF)).thenReturn(expiredApproval());
        when(logins.action(USER, 10L, HANDOFF, "a1a1a1a1")).thenReturn(full);
        when(logins.method(USER, 10L, HANDOFF, "c1c1c1c1")).thenReturn(full.withUnpressed("네이버"));
        when(logins.submit(eq(USER), eq(10L), eq(HANDOFF), any())).thenReturn(full.withRefusedReason(LoginCardState.RefusedReason.SITE_CHANGED, "example.net"));

        String login = "/api/v1/chat/conversations/{id}/handoffs/{handoffId}/login";
        mvc.perform(get(login, CONVERSATION, HANDOFF)).andExpect(status().isOk()).andExpect(jsonPath("$.unpressed").doesNotExist())
            .andExpect(jsonPath("$.refusedReason").doesNotExist()).andExpect(jsonPath("$.refusedSite").doesNotExist());
        mvc.perform(get(login, CONVERSATION, HANDOFF)).andExpect(status().isOk());
        mvc.perform(post(login, CONVERSATION, HANDOFF).contentType(MediaType.APPLICATION_JSON).content("{\"username\":\"u\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.refusedReason").value("site_changed")).andExpect(jsonPath("$.refusedSite").value("example.net"));
        for (String step : List.of("/screen", "/done", "/retry")) {
            mvc.perform(post(login + step, CONVERSATION, HANDOFF)).andExpect(status().isOk());
        }
        mvc.perform(post(login + "/action", CONVERSATION, HANDOFF).contentType(MediaType.APPLICATION_JSON).content("{\"action\":\"a1a1a1a1\"}"))
            .andExpect(status().isOk());
        mvc.perform(post(login + "/method", CONVERSATION, HANDOFF).contentType(MediaType.APPLICATION_JSON).content("{\"id\":\"c1c1c1c1\"}"))
            .andExpect(status().isOk()).andExpect(jsonPath("$.unpressed").value("네이버"));
    }


    @Test
    @DisplayName("접힌 카드(WORKING)의 JSON 에 누른 종류 working 이 나가고 siteMessage, saved 는 null 로 칸이 있다. 사이트 거부 카드에는 두 칸의 값이 나간다")
    void loginCardNewFieldsInJson() throws Exception {
        var card = new LoginCardState("shop.example", "쇼핑몰", LoginStep.CREDENTIALS, List.of("username", "password"), null, "TAB1");
        var rejected = new LoginCardState("shop.example", "쇼핑몰", LoginStep.REJECTED, List.of(), null, "TAB1")
            .withSite("데이터 요청에 실패 하였습니다", "unverified");
        when(logins.view(USER, 10L, HANDOFF)).thenReturn(card.asWorking("credentials"), rejected);

        String login = "/api/v1/chat/conversations/{id}/handoffs/{handoffId}/login";
        mvc.perform(get(login, CONVERSATION, HANDOFF))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.step").value("WORKING"))
            .andExpect(jsonPath("$.working").value("credentials"))
            .andExpect(jsonPath("$", hasKey("siteMessage")))
            .andExpect(jsonPath("$.siteMessage").value(nullValue()))
            .andExpect(jsonPath("$", hasKey("saved")))
            .andExpect(jsonPath("$.saved").value(nullValue()));
        mvc.perform(get(login, CONVERSATION, HANDOFF))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.step").value("REJECTED"))
            .andExpect(jsonPath("$.working").value(nullValue()))
            .andExpect(jsonPath("$.siteMessage").value("데이터 요청에 실패 하였습니다"))
            .andExpect(jsonPath("$.saved").value("unverified"));
    }


    @Test
    @DisplayName("하위 작업의 결과 글과 작업 과정, 질문 답이 계약의 모양이다")
    void subtaskReadsAndAnswersMatchContract() throws Exception {
        when(reads.result(USER, 10L, 7L, 8L)).thenReturn(new SubtaskResultView(8L, "SUCCEEDED", null));
        when(reads.steps(USER, 10L, 7L, 8L, null)).thenReturn(new SubtaskStepsView(List.of(
            new SubtaskStepView("shop_search", new ConnectorToolName("쇼핑", "검색", "shop"), "찾기", "두유", 1200L, false, false),
            new SubtaskStepView(null, null, null, null, null, true, true)), true));
        var chosen = List.of(List.of("예"));
        var answered = new DelegatedAskView(9L, 8L, 2L, List.of(question()), AskState.ANSWERED, null, chosen, NOW);
        when(answers.answer(USER.id(), 10L, 7L, 9L, chosen, null)).thenReturn(answered);
        when(answers.answer(USER.id(), 10L, 7L, 9L, chosen, List.of(List.of(0)))).thenReturn(answered);

        mvc.perform(get("/api/v1/chat/conversations/{id}/works/{workId}/subtasks/{subtaskId}/result", CONVERSATION, 7L, 8L))
            .andExpect(status().isOk());
        mvc.perform(get("/api/v1/chat/conversations/{id}/works/{workId}/subtasks/{subtaskId}/steps", CONVERSATION, 7L, 8L))
            .andExpect(status().isOk());
        mvc.perform(post("/api/v1/chat/conversations/{id}/works/{workId}/asks/{askId}/answer", CONVERSATION, 7L, 9L)
            .contentType(MediaType.APPLICATION_JSON).content("{\"answers\":[[\"예\"]]}")).andExpect(status().isOk());
        mvc.perform(post("/api/v1/chat/conversations/{id}/works/{workId}/asks/{askId}/answer", CONVERSATION, 7L, 9L)
            .contentType(MediaType.APPLICATION_JSON).content("{\"answers\":[[\"예\"]],\"selectedOptionIndexes\":[[0]]}")).andExpect(status().isOk());
    }


    @Test
    @DisplayName("자동 보관 다시 시도는 상태가 있을 때와 대상이 아닐 때 모두 계약의 모양이다")
    void autoVaultRetryMatchesContract() throws Exception {
        when(autoVault.retry(anyLong(), anyLong(), anyString())).thenReturn(
            new ArtifactAutoVaultStatus(AutoVaultState.FAILED, "ARTIFACT_VAULT_FULL"), new ArtifactAutoVaultStatus(null, null));
        String body = "{\"conversationId\":\"" + CONVERSATION + "\",\"messageId\":1,\"path\":\"a.png\"}";

        for (int i = 0; i < 2; i++) {
            mvc.perform(post("/api/v1/artifact-vault/auto/retry").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isOk());
        }
    }


    private static TaskCardView fullWorkCard() {
        var progress = new TaskCardProgress("찾는 중", "shop_search", new ConnectorToolName("쇼핑", "검색", "shop"));
        var report = new SubtaskReportView("ORDER", "화면", "주문함", List.of(
            new SubtaskReportView.Field("수량", "1", "2", "applied", null, false, null),
            new SubtaskReportView.Field("카드", null, null, "waiting", "확인 대기", true, "PAY")),
            new SubtaskReportView.Link("주문 보기", "https://example.com/order"), new SubtaskReportView.SiteLink("쇼핑몰", "https://example.com"), true);
        var ask = new WorkAskView(9L, AGENT, List.of(question()), AskState.CLOSED, AskClosedReason.ENDED, null, NOW);
        var line = new SubtaskLineView(8L, "주문", AGENT, SubtaskLineState.RUNNING, progress, List.of(HANDOFF), List.of(UUID.randomUUID()),
            List.of(UUID.randomUUID()), List.of(ask), report, 3L, NOW, null, null,
            new ExpiredLoginView(HANDOFF, "쇼핑몰", LoginReopen.AVAILABLE));
        var plan = new WorkPlanView.Plan(WorkPlanView.State.PLANNED, NOW, NOW.plusSeconds(60),
            List.of(new WorkPlan.Question("budget", "예산", List.of("1만 원"))), List.of("주소"),
            List.of(new WorkPlanView.Step(8L, "주문", "두유를 주문한다"), new WorkPlanView.Step(9L, "확인", null)));
        return new TaskCardView(null, 4L, TaskCardState.PLAN, AGENT, NOW, List.of(HANDOFF), List.of(), 5L, null, progress, 7L, 6L, true,
            new DeliveryRef(3L, "DELIVERED"), List.of(line, emptyLine()), List.of(), null, List.of(ask), "큰 일", true, plan, "조건: 내일", NOW, 12L, 11L);
    }


    private static SubtaskLineView emptyLine() {
        return new SubtaskLineView(9L, "다음", AgentLabel.of(null), SubtaskLineState.QUEUED, null, List.of(), List.of(), null, null, null, 0L, null, null, null, null);
    }


    private static TaskCardView emptyDelegatedCard() {
        return new TaskCardView(5L, null, TaskCardState.RUNNING, AGENT, NOW, List.of(), List.of(), null, null, null);
    }


    private static AskContent.Question question() {
        return new AskContent.Question(null, "주문할까요?", "확인이 필요해서", false,
            List.of(new AskContent.Option("예", null, null, true), new AskContent.Option("아니요", "🙅", "그만둔다", false)), "권장");
    }


    /** 시간이 지난 승인 화면만 있는 카드다. */
    private static LoginCardState expiredApproval() {
        return new LoginCardState("shop.example", "쇼핑몰", LoginStep.CODE, List.of(), null, "TAB1", new LoginApproval(List.of(), null, true, List.of()));
    }
}
