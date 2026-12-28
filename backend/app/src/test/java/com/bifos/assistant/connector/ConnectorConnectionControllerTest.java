package com.bifos.assistant.connector;

import com.bifos.assistant.connector.connection.application.ConnectionAttachments;
import com.bifos.assistant.connector.connection.application.ConnectionSecretCopies;
import com.bifos.assistant.connector.connection.application.port.ConnectionLifecycleListener;
import com.bifos.assistant.shared.contract.connectors.ScheduledTaskStateView;
import com.bifos.assistant.shared.contract.connectors.ScheduledTaskStatusView;
import com.bifos.assistant.connector.connection.application.port.RemainingBrowserLogins;
import com.bifos.assistant.connector.connection.application.port.ScheduledTaskStates;
import static com.bifos.assistant.shared.contract.OpenApiResponseContract.matchesContract;
import static org.hamcrest.Matchers.hasSize;
import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.bifos.assistant.connector.connection.application.ConnectorBindingAlerts;
import com.bifos.assistant.connector.connection.application.ConnectorBindingService;
import com.bifos.assistant.connector.connection.application.ConnectorConnectionService;
import com.bifos.assistant.connector.connection.application.ConnectorIcons;
import com.bifos.assistant.connector.connection.application.dto.AdminConnectionSnapshot;
import com.bifos.assistant.connector.connection.application.dto.AgentConnectionView;
import com.bifos.assistant.connector.connection.application.dto.ConnectionAttachment;
import com.bifos.assistant.connector.connection.application.dto.BoundAgentSummary;
import com.bifos.assistant.connector.connection.application.dto.ConnectionOAuthRevoke;
import com.bifos.assistant.connector.connection.application.dto.ConnectionSnapshot;
import com.bifos.assistant.connector.connection.application.dto.RemainingBrowserLogin;
import com.bifos.assistant.connector.connection.application.dto.ConnectorCompanionSummary;
import com.bifos.assistant.connector.connection.application.dto.ConnectorFieldSummary;
import com.bifos.assistant.shared.contract.connectors.ConnectorIconView;
import com.bifos.assistant.connector.connection.application.dto.ConnectorOAuthSummary;
import com.bifos.assistant.connector.connection.application.dto.ConnectorOperationFailure;
import com.bifos.assistant.connector.connection.application.dto.ConnectorOption;
import com.bifos.assistant.connector.connection.application.dto.ConnectorSummary;
import com.bifos.assistant.connector.connection.application.dto.ConnectorToolSummary;
import com.bifos.assistant.connector.connection.domain.type.BindingStatus;
import com.bifos.assistant.connector.connection.domain.type.ConnectionStatus;
import com.bifos.assistant.connector.connection.domain.type.ToolApproval;
import com.bifos.assistant.connector.connection.domain.type.ToolRisk;
import com.bifos.assistant.admin.connector.presentation.AdminAgentConnectionController;
import com.bifos.assistant.connector.connection.presentation.ConnectionDtos;
import com.bifos.assistant.admin.connector.presentation.ConnectorConnectionAdminController;
import com.bifos.assistant.connector.connection.presentation.ConnectorConnectionController;
import com.bifos.assistant.hermes.domain.ConnectorAppearance;
import com.bifos.assistant.hermes.domain.ConnectorChange;
import com.bifos.assistant.hermes.domain.ConnectorRelease;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.error.GlobalExceptionHandler;
import java.time.Duration;
import java.time.Instant;
import com.bifos.assistant.connector.connection.domain.SkippedSkill;
import com.bifos.assistant.hermes.domain.ConnectorUseCase;
import com.bifos.assistant.testsupport.ConnectorsResponseContract;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

class ConnectorConnectionControllerTest {
    private static final String DEMO = "demo-notes";
    private static final String TOKEN = "demo_ok_0123456789";
    private static final String BODY = "{\"values\":{\"token\":\"" + TOKEN + "\"}}";
    private static final CurrentUser MEMBER = new CurrentUser(7L, "member@example.com", "사용자", 1L, UserRole.MEMBER);
    private static final CurrentUser ADMIN = new CurrentUser(8L, "admin@example.com", "관리자", 1L, UserRole.ADMIN);

    private static final String AGENT = "a-owned";
    private static final Instant SHOWN = Instant.parse("2026-10-01T00:00:00Z");
    private static final String ICON = "data:image/svg+xml;base64,PHN2Zy8+";
    private static final String LINK = "https://notes.example.test/";
    private static final List<BoundAgentSummary> BINDINGS = List.of(new BoundAgentSummary(
        AGENT, "비서", BindingStatus.PENDING, true, true, true,
        List.of(new SkippedSkill("memo-skill", List.of("sandbox_env_missing"))), true, true, 3));

    private final ConnectorConnectionService service = mock(ConnectorConnectionService.class);
    private final ConnectorBindingService bindingService = mock(ConnectorBindingService.class);
    private final CurrentUserProvider currentUser = mock(CurrentUserProvider.class);
    private final ConnectorBindingAlerts alerts = mock(ConnectorBindingAlerts.class);
    private final ConnectionAttachments attachments = mock(ConnectionAttachments.class);
    private final ConnectionSecretCopies secretCopies = mock(ConnectionSecretCopies.class);
    private final ConnectionLifecycleListener lifecycle = mock(ConnectionLifecycleListener.class);
    private final ScheduledTaskStates scheduledTasks = mock(ScheduledTaskStates.class);
    private final RemainingBrowserLogins browserLogins = mock(RemainingBrowserLogins.class);
    private final ConnectorIcons icons = mock(ConnectorIcons.class);
    private final MockMvc mvc = MockMvcBuilders.standaloneSetup(
        new ConnectorConnectionController(service, icons, attachments, secretCopies, List.of(lifecycle), scheduledTasks, browserLogins,
            currentUser),
        new ConnectorConnectionAdminController(service, currentUser, alerts),
        new AdminAgentConnectionController(bindingService, currentUser))
        .setControllerAdvice(new GlobalExceptionHandler())
        .alwaysExpect(ConnectorsResponseContract.matches())
        .build();


    @BeforeEach
    void setUp() {
        when(currentUser.require()).thenReturn(MEMBER);
        when(currentUser.requireAdmin()).thenReturn(ADMIN);
        when(alerts.staleBefore()).thenReturn(SHOWN.plus(Duration.ofHours(1)));
        when(attachments.attachReady(any(), any())).thenReturn(ConnectionAttachment.skipped(ConnectionAttachment.NOT_READY));
    }


    @Test
    @DisplayName("출처 아이콘 목록은 아이콘이 없는 플러그인을 null 로 내고 계약 모양을 지킨다")
    void iconsKeepNullIconInContractShape() throws Exception {
        when(icons.all()).thenReturn(List.of(new ConnectorIconView(DEMO, "메모", ICON), new ConnectorIconView("plain", "기본", null)));

        mvc.perform(get("/api/v1/connectors/icons"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].icon").value(ICON))
            .andExpect(jsonPath("$[1].id").value("plain"))
            .andExpect(jsonPath("$[1].icon").value(nullValue()));
    }


    @Test
    @DisplayName("카탈로그는 칸 선언과 내 상태를 주고 env 이름을 내보내지 않는다")
    void catalogReturnsFieldsAndMyStatusWithoutEnvNames() throws Exception {
        when(service.catalog(MEMBER))
            .thenReturn(List.of(new ConnectorSummary(
                DEMO,
                "검사용 메모",
                "검사에서만 쓰는 커넥터입니다.",
                new ConnectorAppearance(ICON, LINK, "https://example.com/README.md", "project", new ConnectorRelease(
                    "0.2.0", List.of(new ConnectorChange("0.2.0", "2026-12-02", List.of("메모를 고칠 수 있어요"))),
                    "https://example.com/CHANGELOG.md"), "stable"),
                List.of(
                    new ConnectorFieldSummary("token", "토큰", "", true, true, "^demo_.+$", false, false),
                    new ConnectorFieldSummary("scope", "범위", "", false, false, null, true, true)),
                List.of(new ConnectorToolSummary(
                    "write_note", "메모 쓰기", ToolRisk.WRITE, ToolApproval.REQUIRED, true, "메모를 한 건 남겨요.")),
                ConnectionStatus.PENDING,
                true,
                BINDINGS, false, false, false,
                new ConnectorOAuthSummary("github", false, List.of("token"), "https://accounts.example.test/settings", null),
                List.of(new ConnectorUseCase("start", "시작하기", "메모를 시작해 줘", "설명", null, null)),
                new ConnectorUseCase("start", "시작하기", "메모를 시작해 줘", "설명", null, null),
                true,
                List.of(new ConnectorCompanionSummary("demo-other", "다른 메모", "함께 연결하면 정리까지 해요", true)))));

        MvcResult result = mvc.perform(get("/api/v1/connectors"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].id").value(DEMO))
            .andExpect(jsonPath("$[0].title").value("검사용 메모"))
            .andExpect(jsonPath("$[0].icon").value(ICON))
            .andExpect(jsonPath("$[0].link").value(LINK))
            .andExpect(jsonPath("$[0].readmeUrl").value("https://example.com/README.md"))
            .andExpect(jsonPath("$[0].linkKind").value("project"))
            .andExpect(jsonPath("$[0].tier").value("stable"))
            .andExpect(jsonPath("$[0].readme_url").doesNotExist())
            .andExpect(jsonPath("$[0].version").value("0.2.0"))
            .andExpect(jsonPath("$[0].changes[0].version").value("0.2.0"))
            .andExpect(jsonPath("$[0].changes[0].date").value("2026-12-02"))
            .andExpect(jsonPath("$[0].changes[0].items[0]").value("메모를 고칠 수 있어요"))
            .andExpect(jsonPath("$[0].changelogUrl").value("https://example.com/CHANGELOG.md"))
            .andExpect(jsonPath("$[0].changelog_url").doesNotExist())
            .andExpect(jsonPath("$[0].myStatus").value("PENDING"))
            .andExpect(jsonPath("$[0].available").value(true))
            .andExpect(jsonPath("$[0].ownerBrowser").value(false))
            .andExpect(jsonPath("$[0].ownerBrowserLoginUrl").doesNotExist())
            .andExpect(jsonPath("$[0].oauth.provider").value("github"))
            .andExpect(jsonPath("$[0].oauth.ready").value(false))
            .andExpect(jsonPath("$[0].oauth.fields[0]").value("token"))
            .andExpect(jsonPath("$[0].oauth.settingsUrl").value("https://accounts.example.test/settings"))
            .andExpect(jsonPath("$[0].oauth.clientSecret").doesNotExist())
            .andExpect(jsonPath("$[0].fields[0].key").value("token"))
            .andExpect(jsonPath("$[0].fields[0].secret").value(true))
            .andExpect(jsonPath("$[0].fields[0].pattern").value("^demo_.+$"))
            .andExpect(jsonPath("$[0].fields[1].hasOptions").value(true))
            .andExpect(jsonPath("$[0].fields[1].autoSelectSingle").value(true))
            .andExpect(jsonPath("$[0].tools[0].name").value("write_note"))
            .andExpect(jsonPath("$[0].tools[0].title").value("메모 쓰기"))
            .andExpect(jsonPath("$[0].tools[0].risk").value("WRITE"))
            .andExpect(jsonPath("$[0].tools[0].approval").value("REQUIRED"))
            .andExpect(jsonPath("$[0].tools[0].grant").value(true))
            .andExpect(jsonPath("$[0].tools[0].summary").value("메모를 한 건 남겨요."))
            .andExpect(jsonPath("$[0].tools[0].description").doesNotExist())
            .andExpect(jsonPath("$[0].bindings[0].agentCode").value(AGENT))
            .andExpect(jsonPath("$[0].bindings[0].agentName").value("비서"))
            .andExpect(jsonPath("$[0].bindings[0].status").value("PENDING"))
            .andExpect(jsonPath("$[0].bindings[0].restartRequired").value(true))
            .andExpect(jsonPath("$[0].bindings[0].applyFailed").value(true))
            .andExpect(jsonPath("$[0].bindings[0].skippedSkills[0].name").value("memo-skill"))
            .andExpect(jsonPath("$[0].bindings[0].skippedSkills[0].reasons[0]").value("sandbox_env_missing"))
            .andExpect(jsonPath("$[0].bindings[0].installStalled").value(true))
            .andExpect(jsonPath("$[0].bindings[0].preparing").value(true))
            .andExpect(jsonPath("$[0].startUseCase.id").value("start"))
            .andExpect(jsonPath("$[0].startUseCase.title").value("시작하기"))
            .andExpect(jsonPath("$[0].startUseCase.prompt").value("메모를 시작해 줘"))
            .andExpect(jsonPath("$[0].startUseCase.description").doesNotExist())
            .andExpect(jsonPath("$[0].needsShell").value(true))
            .andExpect(jsonPath("$[0].companions[0].id").value("demo-other"))
            .andExpect(jsonPath("$[0].companions[0].title").value("다른 메모"))
            .andExpect(jsonPath("$[0].companions[0].reason").value("함께 연결하면 정리까지 해요"))
            .andExpect(jsonPath("$[0].companions[0].connected").value(true))
            .andExpect(jsonPath("$[0].fields[0].env").doesNotExist())
            .andExpect(jsonPath("$[0].fields[1].options").doesNotExist())
            .andReturn();
        assertThat(result.getResponse().getContentAsString()).doesNotContain("DEMO_TOKEN");
    }


    @Test
    @DisplayName("카탈로그에서 빠진 내 연결은 available 거짓과 빈 칸으로 나간다")
    void catalogMarksRemovedConnectorAsUnavailableWithEmptyFields() throws Exception {
        when(service.catalog(MEMBER))
            .thenReturn(List.of(new ConnectorSummary(
                DEMO,
                DEMO,
                "",
                ConnectorAppearance.NONE,
                List.of(),
                List.of(),
                ConnectionStatus.READY,
                false,
                List.of())));

        MvcResult result = mvc.perform(get("/api/v1/connectors"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].id").value(DEMO))
            .andExpect(jsonPath("$[0].title").value(DEMO))
            .andExpect(jsonPath("$[0].description").value(""))
            .andExpect(jsonPath("$[0].myStatus").value("READY"))
            .andExpect(jsonPath("$[0].available").value(false))
            // 운영 목록에서 빠진 연결은 실험 구역에서 상태 확인과 해제를 한다(connector-tiers 설계 REQ5).
            .andExpect(jsonPath("$[0].tier").value("experimental"))
            .andExpect(jsonPath("$[0].fields").isEmpty())
            .andExpect(jsonPath("$[0].tools").isEmpty())
            .andReturn();
        // 응답은 null 칸을 빼지 않는다. 화면이 칸이 있는 null 을 받는지 본다.
        assertThat(result.getResponse().getContentAsString()).contains("\"icon\":null", "\"link\":null", "\"readmeUrl\":null", "\"linkKind\":\"service\"");
        // 운영 목록에서 빠진 연결은 버전과 바뀐 점을 보이지 않는다(플러그인 버전 스펙 REQ7).
        assertThat(result.getResponse().getContentAsString()).contains("\"version\":null", "\"changes\":null", "\"changelogUrl\":null");
        assertThat(result.getResponse().getContentAsString())
            .contains("\"startUseCase\":null", "\"needsShell\":false", "\"companions\":[]");
    }


    @Test
    @DisplayName("등록 본문의 profile은 무시하고 로그인 사용자로 등록하며 응답에 비밀 원문과 env 이름과 agentCode 가 없다")
    void registersForLoggedInUserIgnoringProfileInBody() throws Exception {
        when(service.register(any(), any(), any())).thenReturn(snapshot(ConnectionStatus.PENDING));

        MvcResult result = mvc.perform(post("/api/v1/connections/" + DEMO)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"values\":{\"token\":\"" + TOKEN + "\"},\"profile\":\"other-profile\"}"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.connectorId").value(DEMO))
            .andExpect(jsonPath("$.status").value("PENDING"))
            .andExpect(jsonPath("$.secretPrefixes.token").value("demo"))
            .andExpect(jsonPath("$.values.scope").value("a"))
            .andExpect(jsonPath("$.bindings[0].agentCode").value(AGENT))
            .andExpect(jsonPath("$.bindings[0].status").value("PENDING"))
            .andExpect(jsonPath("$.bindings[0].restartRequired").value(true))
            .andExpect(jsonPath("$.bindings[0].skippedSkills[0].name").value("memo-skill"))
            .andExpect(jsonPath("$.agentCode").doesNotExist())
            .andExpect(jsonPath("$.restartRequired").doesNotExist())
            .andReturn();

        assertThat(result.getResponse().getContentAsString()).doesNotContain(TOKEN, "DEMO_TOKEN");
        verify(service).register(MEMBER, DEMO, Map.of("token", TOKEN));
    }


    @Test
    @DisplayName("연결 응답은 저장한 값의 사본이 에이전트 설정에도 남는지 알린다")
    void connectionTellsWhetherSecretIsCopied() throws Exception {
        when(service.read(MEMBER, DEMO)).thenReturn(snapshot(ConnectionStatus.READY));
        when(secretCopies.copied(MEMBER, DEMO)).thenReturn(true, false);

        mvc.perform(get("/api/v1/connections/" + DEMO)).andExpect(jsonPath("$.secretCopied").value(true));
        mvc.perform(get("/api/v1/connections/" + DEMO)).andExpect(jsonPath("$.secretCopied").value(false));
    }


    @Test
    @DisplayName("등록과 확인 뒤 비서에 붙였거나 붙이지 못했으면 연결을 다시 읽어 남은 바인딩을 결과와 함께 주고, 다른 연결 응답에는 그 칸이 비어 있다")
    void registerAndCheckCarryAttachment() throws Exception {
        when(service.register(any(), any(), any())).thenReturn(snapshot(ConnectionStatus.READY));
        when(service.check(MEMBER, DEMO)).thenReturn(snapshot(ConnectionStatus.READY));
        when(service.read(MEMBER, DEMO)).thenReturn(new ConnectionSnapshot(
            DEMO, ConnectionStatus.READY, Map.of(), Map.of(), null,
            List.of(new BoundAgentSummary("a-made", "비서", BindingStatus.READY, false, false)), 0));
        when(attachments.attachReady(MEMBER, DEMO))
            .thenReturn(ConnectionAttachment.attached("a-made", "비서"))
            .thenReturn(ConnectionAttachment.failed(ErrorCode.AGENT_LIMIT_REACHED.name()));

        mvc.perform(post("/api/v1/connections/" + DEMO).contentType(MediaType.APPLICATION_JSON).content(BODY))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.attachment.status").value("ATTACHED"))
            .andExpect(jsonPath("$.attachment.reason").isEmpty())
            .andExpect(jsonPath("$.bindings[0].agentCode").value("a-made"));
        mvc.perform(post("/api/v1/connections/" + DEMO + "/check"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.attachment.status").value("FAILED"))
            .andExpect(jsonPath("$.attachment.reason").value("AGENT_LIMIT_REACHED"))
            .andExpect(jsonPath("$.bindings[0].agentCode").value("a-made"));
        mvc.perform(get("/api/v1/connections/" + DEMO))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.attachment").isEmpty());
        // 준비된 등록과 확인은 붙이기 다음에 연결 준비를 알린다. 읽기는 알리지 않는다(ADR-20261130 / plugin-routines)
        verify(lifecycle, times(2)).ready(MEMBER, DEMO);
    }


    @Test
    @DisplayName("연결 다시 확인은 확인 도중 예외가 나도 붙이기 실패 횟수를 먼저 지운다")
    void checkForgetsFailuresEvenWhenCheckThrows() throws Exception {
        when(service.check(MEMBER, DEMO)).thenThrow(new ConnectorOperationFailure());

        mvc.perform(post("/api/v1/connections/{id}/check", DEMO)).andExpect(status().is5xxServerError());

        verify(attachments).forgetFailures(MEMBER, DEMO);
        verify(attachments, never()).attachReady(any(), any());
    }


    @Test
    @DisplayName("다시 붙이기를 멈춘 준비된 연결을 읽으면 까닭을 담고, 해제한 연결에는 담지 않는다")
    void readCarriesReasonWhenRetryStopped() throws Exception {
        when(service.read(MEMBER, DEMO)).thenReturn(snapshot(ConnectionStatus.READY)).thenReturn(snapshot(ConnectionStatus.DISCONNECTED));
        when(attachments.stopped(MEMBER, DEMO))
            .thenReturn(Optional.of(ConnectionAttachment.failed(ErrorCode.AGENT_SANDBOX_UNAVAILABLE.name())));

        mvc.perform(get("/api/v1/connections/" + DEMO))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.attachment.status").value("FAILED"))
            .andExpect(jsonPath("$.attachment.reason").value("AGENT_SANDBOX_UNAVAILABLE"));
        mvc.perform(get("/api/v1/connections/" + DEMO))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.attachment").isEmpty());
    }


    @Test
    @DisplayName("연결 응답은 그 플러그인이 선언한 정기 작업의 상태를 읽을 때 계산해 담고, 선언이 없으면 빈 목록이다")
    void connectionCarriesScheduledTaskStates() throws Exception {
        when(service.read(MEMBER, DEMO)).thenReturn(snapshot(ConnectionStatus.READY));
        when(scheduledTasks.of(MEMBER, DEMO)).thenReturn(List.of(
            new ScheduledTaskStateView("month-end-review", "말일 지출 리뷰", ScheduledTaskStatusView.LIMIT_REACHED)))
            .thenReturn(List.of());

        mvc.perform(get("/api/v1/connections/" + DEMO))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.scheduledTasks[0].key").value("month-end-review"))
            .andExpect(jsonPath("$.scheduledTasks[0].title").value("말일 지출 리뷰"))
            .andExpect(jsonPath("$.scheduledTasks[0].state").value("LIMIT_REACHED"));
        mvc.perform(get("/api/v1/connections/" + DEMO))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.scheduledTasks").isEmpty());
    }


    @Test
    @DisplayName("연결 응답은 비서가 마지막으로 성공해 쓴 시각을 싣고, 쓴 적이 없으면 null 이다")
    void connectionCarriesLastUse() throws Exception {
        when(service.read(MEMBER, DEMO))
            .thenReturn(new ConnectionSnapshot(DEMO, ConnectionStatus.READY, Map.of(), Map.of(), null, SHOWN, List.of(), 0, null, null, null, null))
            .thenReturn(snapshot(ConnectionStatus.READY));

        mvc.perform(get("/api/v1/connections/" + DEMO)).andExpect(status().isOk()).andExpect(jsonPath("$.lastUsedAt").value(SHOWN.toString()));
        mvc.perform(get("/api/v1/connections/" + DEMO)).andExpect(status().isOk()).andExpect(jsonPath("$.lastUsedAt").value((Object)null));
    }


    @Test
    @DisplayName("겹친 다른 요청이 먼저 붙여 건너뛰었으면 붙기 전 모습 대신 연결을 다시 읽어 붙은 에이전트를 준다")
    void alreadyBoundByConcurrentRequestRereadsConnection() throws Exception {
        when(service.check(MEMBER, DEMO)).thenReturn(new ConnectionSnapshot(
            DEMO, ConnectionStatus.READY, Map.of(), Map.of(), null, List.of(), 0));
        when(service.read(MEMBER, DEMO)).thenReturn(new ConnectionSnapshot(
            DEMO, ConnectionStatus.READY, Map.of(), Map.of(), null,
            List.of(new BoundAgentSummary("a-made", "비서", BindingStatus.PENDING, true, false)), 0));
        when(attachments.attachReady(MEMBER, DEMO))
            .thenReturn(ConnectionAttachment.skipped(ConnectionAttachment.ALREADY_BOUND));

        mvc.perform(post("/api/v1/connections/" + DEMO + "/check"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.attachment").isEmpty())
            .andExpect(jsonPath("$.bindings[0].agentCode").value("a-made"));
    }


    @Test
    @DisplayName("값 요청의 문자열 표현과 잘못된 JSON은 원문을 노출하지 않는다")
    void hidesValuesInToStringAndMalformedJson() throws Exception {
        assertThat(new ConnectionDtos.ValuesRequest(Map.of("token", TOKEN)).toString())
            .doesNotContain(TOKEN);
        MvcResult result = mvc.perform(post("/api/v1/connections/" + DEMO)
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"values\":{\"token\":[\"" + TOKEN + "\"]}}"))
            .andExpect(status().isBadRequest())
            .andExpect(matchesContract("connectors"))
            .andExpect(jsonPath("$.*").value(hasSize(2)))
            .andExpect(jsonPath("$.code").value("VALIDATION_FAILED"))
            .andReturn();
        assertThat(result.getResponse().getContentAsString()).doesNotContain(TOKEN);
        verifyNoInteractions(service);
    }


    @Test
    @DisplayName("인증되지 않은 연결 조회는 401을 돌려준다")
    void returns401ForUnauthenticatedConnectionLookup() throws Exception {
        when(currentUser.require()).thenThrow(new ApiException(ErrorCode.UNAUTHENTICATED, "sign in first"));

        mvc.perform(get("/api/v1/connections/" + DEMO))
            .andExpect(status().isUnauthorized())
            .andExpect(jsonPath("$.code").value(ErrorCode.UNAUTHENTICATED.name()));

        verifyNoInteractions(service);
    }


    @Test
    @DisplayName("연결 조회는 경로의 커넥터를 로그인 사용자의 것으로만 읽는다")
    void readsConnectionOnlyForLoggedInUser() throws Exception {
        when(service.read(MEMBER, DEMO)).thenReturn(snapshot(ConnectionStatus.READY));

        mvc.perform(get("/api/v1/connections/" + DEMO))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("READY"));

        verify(service).read(MEMBER, DEMO);
    }


    @Test
    @DisplayName("선택지는 로그인 사용자의 작성 중인 값으로 읽고 값을 응답하지 않는다")
    void readsOptionsWithCandidateValuesWithoutEchoingThem() throws Exception {
        when(service.options(MEMBER, DEMO, "scope", Map.of("token", TOKEN)))
            .thenReturn(List.of(new ConnectorOption("a", "범위 A")));

        MvcResult result = mvc.perform(post("/api/v1/connections/" + DEMO + "/options/scope")
            .contentType(MediaType.APPLICATION_JSON)
            .content(BODY))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].value").value("a"))
            .andExpect(jsonPath("$[0].label").value("범위 A"))
            .andReturn();

        assertThat(result.getResponse().getContentAsString()).doesNotContain(TOKEN);
    }


    @Test
    @DisplayName("확인과 해제는 요청 본문 없이 로그인 사용자로 수행한다")
    void checksAndDisconnectsForLoggedInUserWithoutRequestBody() throws Exception {
        when(service.check(MEMBER, DEMO)).thenReturn(snapshot(ConnectionStatus.PENDING));
        when(service.disconnect(MEMBER, DEMO))
            .thenReturn(new ConnectionSnapshot(DEMO, ConnectionStatus.DISCONNECTED, Map.of(), Map.of(), null, List.of(), 0)
                .withOAuthRevoke(new ConnectionOAuthRevoke(
                    ConnectionOAuthRevoke.Status.FAILED, "https://accounts.example.test/settings", null)));

        mvc.perform(post("/api/v1/connections/" + DEMO + "/check"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("PENDING"))
            .andExpect(jsonPath("$.undeclaredTools").value(2))
            .andExpect(jsonPath("$.oauthRevoke").isEmpty());
        mvc.perform(delete("/api/v1/connections/" + DEMO))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("DISCONNECTED"))
            .andExpect(jsonPath("$.bindings").isEmpty())
            .andExpect(jsonPath("$.secretPrefixes").isEmpty())
            .andExpect(jsonPath("$.oauthRevoke.status").value("failed"))
            .andExpect(jsonPath("$.oauthRevoke.settingsUrl").value("https://accounts.example.test/settings"))
            .andExpect(jsonPath("$.oauthRevoke.installSettingsUrl").isEmpty());

        verify(service).check(MEMBER, DEMO);
        verify(service).disconnect(MEMBER, DEMO);
        // 준비되지 않은 확인은 알리지 않고, 해제는 커밋 뒤 해제를 알린다
        verify(lifecycle, never()).ready(any(), any());
        verify(lifecycle).disconnected(MEMBER, DEMO);
    }


    @Test
    @DisplayName("해제 응답은 서비스 쪽 허락을 거두지 못했어도 남은 로그인의 사이트 이름을 주고, 다시 해제해도 지금 상태로 다시 알린다")
    void disconnectTellsRemainingBrowserLogin() throws Exception {
        ConnectionSnapshot disconnected = new ConnectionSnapshot(DEMO, ConnectionStatus.DISCONNECTED, Map.of(), Map.of(), null, List.of(), 0);
        when(service.disconnect(MEMBER, DEMO))
            .thenReturn(disconnected.withOAuthRevoke(new ConnectionOAuthRevoke(ConnectionOAuthRevoke.Status.FAILED, null, null)))
            .thenReturn(disconnected);
        when(browserLogins.of(MEMBER, DEMO))
            .thenReturn(RemainingBrowserLogin.remains(List.of("Google"), true))
            .thenReturn(RemainingBrowserLogin.unknown(false));

        mvc.perform(delete("/api/v1/connections/" + DEMO))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.oauthRevoke.status").value("failed"))
            .andExpect(jsonPath("$.browserLogin.status").value("REMAINS"))
            .andExpect(jsonPath("$.browserLogin.siteNames[0]").value("Google"))
            .andExpect(jsonPath("$.browserLogin.browserEnabled").value(true));
        mvc.perform(delete("/api/v1/connections/" + DEMO))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.oauthRevoke").isEmpty())
            .andExpect(jsonPath("$.browserLogin.status").value("UNKNOWN"))
            .andExpect(jsonPath("$.browserLogin.siteNames").isEmpty())
            .andExpect(jsonPath("$.browserLogin.browserEnabled").value(false));
    }


    @Test
    @DisplayName("해제가 끝나지 않았거나 해제가 아닌 응답에는 남은 로그인을 알리지 않는다")
    void onlyFinishedDisconnectTellsBrowserLogin() throws Exception {
        when(service.disconnect(MEMBER, DEMO)).thenReturn(snapshot(ConnectionStatus.PENDING));
        when(service.check(MEMBER, DEMO)).thenReturn(snapshot(ConnectionStatus.PENDING));

        mvc.perform(delete("/api/v1/connections/" + DEMO)).andExpect(status().isOk()).andExpect(jsonPath("$.browserLogin").isEmpty());
        mvc.perform(post("/api/v1/connections/" + DEMO + "/check")).andExpect(status().isOk()).andExpect(jsonPath("$.browserLogin").isEmpty());

        verify(browserLogins, never()).of(any(), any());
    }


    @Test
    @DisplayName("커넥터 오류 코드는 정해진 HTTP 상태로 나간다")
    void connectorErrorCodesMapToDocumentedStatuses() throws Exception {
        expectRegisterFailure(new ApiException(ErrorCode.CONNECTOR_NOT_FOUND, "no such connector"), 404);
        expectRegisterFailure(new ApiException(ErrorCode.CONNECTOR_CREDENTIAL_REJECTED, "rejected"), 400);
        expectRegisterFailure(new ApiException(ErrorCode.CONNECTOR_FORBIDDEN, "forbidden"), 403);
        expectRegisterFailure(new ApiException(ErrorCode.CONNECTOR_UNAVAILABLE, "unavailable"), 503);
        expectRegisterFailure(new ApiException(ErrorCode.VALIDATION_FAILED, "invalid"), 400);
        expectRegisterFailure(new ConnectorOperationFailure(), 502);
    }


    @Test
    @DisplayName("호출 제한에 걸린 선택지 조회는 429 와 CONNECTOR_RATE_LIMITED 를 돌려준다")
    void returns429WhenOptionsCallIsRateLimited() throws Exception {
        when(service.options(any(), any(), any(), any()))
            .thenThrow(new ApiException(ErrorCode.CONNECTOR_RATE_LIMITED, "too many connector calls"));

        MvcResult result = mvc.perform(post("/api/v1/connections/" + DEMO + "/options/scope")
            .contentType(MediaType.APPLICATION_JSON)
            .content(BODY))
            .andExpect(status().isTooManyRequests())
            .andExpect(jsonPath("$.code").value("CONNECTOR_RATE_LIMITED"))
            .andReturn();

        assertThat(result.getResponse().getContentAsString()).doesNotContain(TOKEN);
    }


    @Test
    @DisplayName("MEMBER는 관리자 목록을 읽지 못한다")
    void forbidsMemberFromReadingAdminList() throws Exception {
        when(currentUser.requireAdmin())
            .thenThrow(new ApiException(ErrorCode.FORBIDDEN, "administrator access is required"));

        mvc.perform(get("/api/v1/admin/connections"))
            .andExpect(matchesContract("admin"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.code").value(ErrorCode.FORBIDDEN.name()));

        verify(service, never()).listForAdmin(any());
    }


    @Test
    @DisplayName("관리자 목록은 바인딩마다 재시작 대기 시각과 실패 여부, 서버가 준비하는 중인지와 첫 설치가 멈췄는지를 주고, 다시 확인은 실패했거나 멈췄거나 대기가 24시간 넘은 PENDING 줄만이며, 다른 사용자의 비밀 앞부분과 칸 값을 내보내지 않는다")
    void adminListHidesOtherUsersPrefixesAndValues() throws Exception {
        Instant recent = SHOWN.plus(Duration.ofHours(2));
        when(service.listForAdmin(ADMIN))
            .thenReturn(List.of(
                new AdminConnectionSnapshot(DEMO, 7L, "사용자", AGENT, BindingStatus.PENDING, true, SHOWN, 3, false, SHOWN, false, false, true),
                new AdminConnectionSnapshot(DEMO, 7L, "사용자", "a-recent", BindingStatus.PENDING, true, recent, 0, false, recent, false, false, true),
                new AdminConnectionSnapshot(DEMO, 7L, "사용자", "a-failed", BindingStatus.PENDING, false, null, 0, true, recent, false, false, false),
                new AdminConnectionSnapshot(DEMO, 7L, "사용자", "a-installing", BindingStatus.PENDING, false, null, 0, true, SHOWN, true, false, false),
                new AdminConnectionSnapshot(DEMO, 7L, "사용자", "a-ready", BindingStatus.READY, false, null, 1, false, null, false, false, false),
                new AdminConnectionSnapshot(DEMO, 7L, "사용자", "a-stalled", BindingStatus.PENDING, false, null, 0, false, null, false, true, false),
                new AdminConnectionSnapshot(DEMO, 7L, "사용자", "a-retrying", BindingStatus.PENDING, false, null, 0, false, null, false, false, true)));

        mvc.perform(get("/api/v1/admin/connections"))
            .andExpect(matchesContract("admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$[0].connectorId").value(DEMO))
            .andExpect(jsonPath("$[0].userId").value(7))
            .andExpect(jsonPath("$[0].displayName").value("사용자"))
            .andExpect(jsonPath("$[0].agentCode").value(AGENT))
            .andExpect(jsonPath("$[0].status").value("PENDING"))
            .andExpect(jsonPath("$[0].restartRequired").value(true))
            .andExpect(jsonPath("$[0].restartRequiredSince").value("2026-10-01T00:00:00Z"))
            .andExpect(jsonPath("$[0].undeclaredTools").value(3))
            .andExpect(jsonPath("$[0].applyFailed").value(false))
            .andExpect(jsonPath("$[0].waitingSince").value("2026-10-01T00:00:00Z"))
            .andExpect(jsonPath("$[0].recheckable").value(true))
            .andExpect(jsonPath("$[1].recheckable").value(false))
            .andExpect(jsonPath("$[2].applyFailed").value(true))
            .andExpect(jsonPath("$[2].recheckable").value(true))
            .andExpect(jsonPath("$[3].recheckable").value(false))
            .andExpect(jsonPath("$[4].recheckable").value(false))
            .andExpect(jsonPath("$[0].preparing").value(true))
            .andExpect(jsonPath("$[0].installStalled").value(false))
            .andExpect(jsonPath("$[5].preparing").value(false))
            .andExpect(jsonPath("$[5].installStalled").value(true))
            .andExpect(jsonPath("$[5].recheckable").value(true))
            .andExpect(jsonPath("$[6].preparing").value(true))
            .andExpect(jsonPath("$[6].recheckable").value(false))
            .andExpect(jsonPath("$[0].secretPrefixes").doesNotExist())
            .andExpect(jsonPath("$[0].values").doesNotExist());
    }


    @Test
    @DisplayName("관리자 반영 완료는 에이전트와 커넥터의 경로로 본 시각을 넘기고 응답에 비밀 앞부분과 칸 값이 없다")
    void adminConfirmUsesAgentPathAndHidesPrefixesAndValues() throws Exception {
        when(bindingService.confirmApplied(ADMIN, AGENT, DEMO, SHOWN))
            .thenReturn(new AgentConnectionView(
                DEMO, "검사용 메모", ConnectionStatus.READY, true, BindingStatus.READY, false, false, false, 3, List.of(), List.of(), false, false));

        mvc.perform(post("/api/v1/admin/agents/" + AGENT + "/connections/" + DEMO + "/confirm")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{\"restartRequiredSince\":\"2026-10-01T00:00:00Z\"}"))
            .andExpect(matchesContract("admin"))
            .andExpect(status().isOk())
            .andExpect(jsonPath("$.connectorId").value(DEMO))
            .andExpect(jsonPath("$.bound").value(true))
            .andExpect(jsonPath("$.status").value("READY"))
            .andExpect(jsonPath("$.restartRequired").value(false))
            .andExpect(jsonPath("$.applyFailed").value(false))
            .andExpect(jsonPath("$.secretPrefixes").doesNotExist())
            .andExpect(jsonPath("$.values").doesNotExist());

        verify(bindingService).confirmApplied(ADMIN, AGENT, DEMO, SHOWN);
    }


    @Test
    @DisplayName("관리자 반영 완료의 다시 재시작 거절은 409 와 CONNECTOR_RESTART_AGAIN 이고 본 시각이 없으면 null 로 넘긴다")
    void adminConfirmRestartAgainIsConflict() throws Exception {
        when(bindingService.confirmApplied(ADMIN, AGENT, DEMO, null))
            .thenThrow(new ApiException(ErrorCode.CONNECTOR_RESTART_AGAIN, "again"));

        mvc.perform(post("/api/v1/admin/agents/" + AGENT + "/connections/" + DEMO + "/confirm")
            .contentType(MediaType.APPLICATION_JSON)
            .content("{}"))
            .andExpect(matchesContract("admin"))
            .andExpect(status().isConflict())
            .andExpect(jsonPath("$.code").value("CONNECTOR_RESTART_AGAIN"));
    }


    private void expectRegisterFailure(ApiException failure, int status) throws Exception {
        doThrow(failure).when(service).register(any(), any(), any());

        MvcResult result = mvc.perform(post("/api/v1/connections/" + DEMO)
            .contentType(MediaType.APPLICATION_JSON)
            .content(BODY))
            .andExpect(status().is(status))
            .andExpect(jsonPath("$.code").value(failure.code().name()))
            .andReturn();
        assertThat(result.getResponse().getContentAsString()).doesNotContain(TOKEN);
    }


    private static ConnectionSnapshot snapshot(ConnectionStatus status) {
        return new ConnectionSnapshot(DEMO, status, Map.of("token", "demo"), Map.of("scope", "a"), null, BINDINGS, 2);
    }
}
