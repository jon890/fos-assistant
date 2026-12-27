package com.bifos.assistant.mcp;

import com.bifos.assistant.testsupport.McpInvalidParams;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.browser.application.BrowserAgentControl;
import com.bifos.assistant.browser.application.UserBrowserService;
import com.bifos.assistant.browser.domain.BrowserWindow;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.connector.handoff.application.WorkSubtaskReads;
import com.bifos.assistant.connector.handoff.application.dto.SubtaskResultView;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import com.bifos.assistant.orchestration.subtask.infra.repository.DelegatedSubtaskRepository;
import com.bifos.assistant.user.domain.AllowedPerson;
import com.bifos.assistant.user.infra.repository.AllowedPersonRepository;
import com.bifos.assistant.runtime.application.dto.RunEvent;
import com.bifos.assistant.runtime.application.dto.RunEventKind;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.FakeCdpTargets;
import com.bifos.assistant.testsupport.OverrideProperties;
import com.bifos.assistant.usage.execution.application.ExecutionEventRecorder;
import com.bifos.assistant.usage.execution.application.SubtaskSteps;
import com.bifos.assistant.usage.execution.application.dto.SubtaskStepView;
import com.bifos.assistant.usage.execution.application.dto.SubtaskStepsView;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 브라우저 도구의 조작 목적이 실제 HTTP MCP 호출에서 끝 사건 줄까지 가고, 줄 읽기 API 가 요청자의 줄만 가린 채 주는지 본다
 * (docs/features/agent/multi-task-card/design.md 의 「작업 과정과 조작 수」, 스펙 REQ12).
 *
 * <p>Hermes 사건 스트림은 대역 없이 사건을 받는 쪽과 같은 순서(기록기로 만들고 저장한 뒤 저장 뒤 처리)로 직접 넣는다. Chrome 의 탭 창구만 대역이다.
 */
@BackendIntegrationTest
@OverrideProperties("assistant.browser.enabled=true")
class McpBrowserPurposeStepsTest {
    private static final String PROFILE = "mcp-browser-purpose";
    private static final String TITLE = "조작 목적 대화";

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AppUserRepository users;

    @Autowired
    AllowedPersonRepository people;

    @Autowired
    AgentRepository agents;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository events;

    @Autowired
    ExecutionEventRecorder recorder;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    DelegatedSubtaskRepository subtasks;

    @Autowired
    UserBrowserService browsers;

    @Autowired
    BrowserAgentControl control;

    @Autowired
    FakeCdpTargets cdp;

    @Autowired
    WorkSubtaskReads reads;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private AppUser dad;
    private AllowedPerson dadAccess;
    private Agent agent;
    private Conversation conversation;
    private String token;
    private String root;
    private AgentExecution run;
    private DelegatedSubtask line;


    @BeforeEach
    void setUp() {
        clean();
        dad = users.save(AppUser.of("purpose-dad-" + UUID.randomUUID() + "@example.com", "아빠", 4474L, UserRole.MEMBER));
        dadAccess = people.save(AllowedPerson.of(dad.email(), dad.displayName(), "purpose-dad-" + dad.id()));
        token = tokens.issue(PROFILE, "browser-purpose").rawToken();
        agent = agents.save(Agent.of(
            "browser-purpose-agent", "커리어", PROFILE, "http://runtime.test/p/" + PROFILE, CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, dad.id()));
        conversation = conversations.save(Conversation.startedBy(dad.id(), TITLE, agent.id(), Instant.now()));
        root = McpCallSigner.newRoot();
        run = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, root);
        line = subtask(conversation);
        browsers.create(dad.id());
        browsers.start(dad.id());
        control.setUser(current(dad), true);
        cdp.pages.add(new BrowserWindow("TAB1", "프로필", "https://www.linkedin.com/in/me"));
    }


    @AfterEach
    void tearDown() {
        try {
            clean();
        } finally {
            if (dadAccess != null) {
                people.delete(dadAccess);
            }
        }
    }


    @Test
    @DisplayName("purpose 를 준 조작은 가려 암호화한 목적이 끝 줄에 남고, 줄 API 가 목적을 순서대로 주며 마지막 줄만 달라고 하면 그 줄만 순서대로 준다. 목적이 없는 줄은 지금 문구로 둔다")
    void purposeReachesTheStepsApiMasked() throws Exception {
        JsonNode opened = call("browser_page_open", "call-open",
            json.createObjectNode().put("url", "https://www.linkedin.com/in/me").put("purpose", "dad.kim@example.com 프로필   열기"));
        JsonNode read = call("browser_page_read", "call-read", json.createObjectNode());
        assertThat(opened.has("result") && !opened.path("result").path("isError").asBoolean()).as(opened.toString()).isTrue();
        assertThat(read.has("result")).as(read.toString()).isTrue();
        attachRunToLine();

        ExecutionEvent openEnd = completed("mcp__fos_ctx__browser_page_open", "call-open", 1);
        completed("mcp__fos_ctx__browser_page_read", "call-read", 2);

        Map<String, Object> stored = jdbc.queryForMap("SELECT purpose_text, purpose_key_id FROM execution_event WHERE id = ?", openEnd.id());
        assertThat(stored.get("purpose_key_id")).as(stored.toString()).isNotNull();
        assertThat((String)stored.get("purpose_text")).doesNotContain("프로필", "example.com");
        SubtaskStepsView view = reads.steps(current(dad), conversation.id(), line.workId(), line.id());
        assertThat(view.truncated()).isFalse();
        assertThat(view.steps()).extracting(SubtaskStepView::toolName)
            .containsExactly("mcp__fos_ctx__browser_page_open", "mcp__fos_ctx__browser_page_read");
        assertThat(view.steps()).extracting(SubtaskStepView::purpose).containsExactly("[가림] 프로필 열기", null);
        // 진행 중 카드의 최근 줄은 마지막 줄만 일어난 순서로 받고, 앞에 줄이 더 있으면 알린다(work-in-view 설계 "최근 세 줄")
        SubtaskStepsView latest = reads.steps(current(dad), conversation.id(), line.workId(), line.id(), 1);
        assertThat(latest.truncated()).isTrue();
        assertThat(latest.steps()).extracting(SubtaskStepView::toolName).containsExactly("mcp__fos_ctx__browser_page_read");
        assertThat(reads.steps(current(dad), conversation.id(), line.workId(), line.id(), 3).steps()).extracting(SubtaskStepView::purpose)
            .containsExactly("[가림] 프로필 열기", null);
    }


    @Test
    @DisplayName("purpose 가 글이 아니거나 200자(코드 포인트)를 넘으면 인자 오류이고 목적을 맡기지 않는다")
    void malformedPurposeIsInvalidParams() throws Exception {
        JsonNode number = call("browser_page_open", "call-number", json.createObjectNode().put("url", "https://www.linkedin.com/").put("purpose", 3));
        JsonNode longer = call("browser_page_read", "call-long", json.createObjectNode().put("purpose", "가".repeat(201)));
        JsonNode emoji = call("browser_page_read", "call-emoji", json.createObjectNode().put("purpose", "😀".repeat(200)));
        attachRunToLine();
        completed("mcp__fos_ctx__browser_page_open", "call-number", 1);

        assertThat(McpInvalidParams.is(number)).isTrue();
        assertThat(McpInvalidParams.is(longer)).isTrue();
        assertThat(McpInvalidParams.is(emoji)).as("상한은 스키마처럼 코드 포인트로 센다").isFalse();
        assertThat(reads.steps(current(dad), conversation.id(), line.workId(), line.id()).steps())
            .singleElement().satisfies(step -> assertThat(step.purpose()).isNull());
    }


    @Test
    @DisplayName("줄 결과는 끝남의 결과 글을 가려 주고, 다른 사용자나 다른 대화, 다른 일의 줄은 없는 대화와 같은 답이다")
    void resultIsMaskedAndOtherLinesAreHidden() {
        AgentExecution answer = McpCallSigner.running(executions, agents, dad.id(), conversation.id(), PROFILE, McpCallSigner.newRoot());
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED', subtask_id = ?, output_text = ?, output_key_id = NULL WHERE id = ?",
            line.id(), "연락처 010-1234-5678 로 저장했어요. 금액 12,800원", answer.id());
        jdbc.update("UPDATE delegated_subtask SET status = 'SUCCEEDED', result_execution_id = ? WHERE id = ?", answer.id(), line.id());
        Conversation other = conversations.save(Conversation.startedBy(dad.id(), TITLE, agent.id(), Instant.now()));
        DelegatedSubtask elsewhere = subtask(other);
        AppUser mom = users.save(AppUser.of("purpose-mom-" + UUID.randomUUID() + "@example.com", "엄마", 4474L, UserRole.MEMBER));

        SubtaskResultView result = reads.result(current(dad), conversation.id(), line.workId(), line.id());

        assertThat(result.status()).isEqualTo("SUCCEEDED");
        assertThat(result.text()).isEqualTo("연락처 [가림] 로 저장했어요. 금액 12,800원");
        List<Runnable> hidden = List.of(
            () -> reads.result(current(dad), conversation.id(), line.workId(), elsewhere.id()),
            () -> reads.steps(current(dad), conversation.id(), elsewhere.workId(), elsewhere.id()),
            () -> reads.result(current(dad), conversation.id(), elsewhere.workId(), line.id()),
            () -> reads.steps(current(mom), conversation.id(), line.workId(), line.id()),
            () -> reads.result(current(dad), conversation.id(), line.workId(), line.id() + 1_000_000));
        assertThat(hidden).allSatisfy(read -> assertThatThrownBy(read::run).isInstanceOfSatisfying(ApiException.class,
            ex -> assertThat(ex.code()).isEqualTo(ErrorCode.CONVERSATION_NOT_FOUND)));
    }


    @Test
    @DisplayName("중계 도구로 부른 브라우저 줄의 덧붙임은 실행 기록 화면처럼 중계 도구 이름으로 판단해 MEMBER 에게 숨긴다. 이름은 실제로 부른 도구다")
    void relayedBrowserDetailFollowsTheRecordedTool() {
        attachRunToLine();
        ExecutionEvent direct = completed("mcp__fos_ctx__browser_page_open", "call-direct", 1);
        ExecutionEvent relayed = completed(ExecutionEvent.BRIDGE_TOOL, "call-relay", 2);
        jdbc.update("UPDATE execution_event SET detail = 'linkedin.com' WHERE id IN (?, ?)", direct.id(), relayed.id());
        jdbc.update("UPDATE execution_event SET called_tool_name = 'mcp__fos_ctx__browser_page_open' WHERE id = ?", relayed.id());

        SubtaskStepsView view = reads.steps(current(dad), conversation.id(), line.workId(), line.id());

        assertThat(view.steps()).extracting(SubtaskStepView::toolName)
            .containsExactly("mcp__fos_ctx__browser_page_open", "mcp__fos_ctx__browser_page_open");
        assertThat(view.steps()).extracting(SubtaskStepView::detail).containsExactly("linkedin.com", null);
    }


    @Test
    @DisplayName("맡긴 일의 줄은 걸린 시간과 시작 줄의 검색어, 읽은 사이트 이름, 사진 질문을 가려 주고, 명령과 도구 결과는 관리자에게도 주지 않는다")
    void stepsCarryDurationAndMaskedTargets() {
        attachRunToLine();
        toolCall(1, "web_search", "call-search", "010-1234-5678 제주 날씨", "검색 결과 글", 1_200L);
        toolCall(3, "web_extract", "call-extract", "https://example.com/private/path?token=abc", "페이지 본문", 900L);
        toolCall(5, "terminal", "call-command", "cat /srv/private/file", "파일 내용", null);
        toolCall(7, "web_search", null, "호출 번호가 없는 검색어", null, 300L);
        toolCall(9, "vision_analyze", "call-photo", "010-1234-5678 이 적힌 간판인가요?", "사진 설명 글", 700L);
        CurrentUser admin = new CurrentUser(dad.id(), dad.email(), dad.displayName(), dad.groupId(), UserRole.ADMIN);

        for (CurrentUser viewer : List.of(current(dad), admin)) {
            List<SubtaskStepView> all = reads.steps(viewer, conversation.id(), line.workId(), line.id()).steps();
            assertThat(all).extracting(SubtaskStepView::detail).containsExactly("[가림] 제주 날씨", "example.com", null, null, "[가림] 이 적힌 간판인가요?");
            assertThat(all).extracting(SubtaskStepView::durationMs).containsExactly(1_200L, 900L, null, 300L, 700L);
            assertThat(reads.steps(viewer, conversation.id(), line.workId(), line.id(), 3).steps()).extracting(SubtaskStepView::detail)
                .containsExactly(null, null, "[가림] 이 적힌 간판인가요?");
        }
    }


    @Test
    @DisplayName("HTTP 로는 대화의 공개 번호로 읽고, 남의 대화는 404 이며, 상한을 넘는 줄은 자르고 알리고, 마지막 줄 요청은 20줄까지로 맞추고, 풀지 못한 목적은 비운다")
    void stepsOverHttp() throws Exception {
        attachRunToLine();
        ExecutionEvent broken = completed("mcp__fos_ctx__browser_page_open", "call-broken", 1);
        jdbc.update("UPDATE execution_event SET purpose_text = 'not-a-sealed-value', purpose_key_id = 1 WHERE id = ?", broken.id());
        for (int i = 0; i < SubtaskSteps.MAX_STEPS; i++) {
            events.save(ExecutionEvent.builder().executionId(run.id()).sequence(i + 2).eventType(ExecutionEventType.TOOL_COMPLETED)
                .toolName("mcp__fos_ctx__browser_tabs").occurredAt(Instant.now()).build());
        }
        AppUser mom = users.save(AppUser.of("purpose-mom-" + UUID.randomUUID() + "@example.com", "엄마", 4474L, UserRole.MEMBER));
        AllowedPerson momAccess = people.save(AllowedPerson.of(mom.email(), mom.displayName(), "purpose-mom-" + mom.id()));
        try {
            HttpResponse<String> own = get(dad, "/steps");
            HttpResponse<String> others = get(mom, "/steps");

            assertThat(own.statusCode()).as(own.body()).isEqualTo(200);
            JsonNode body = json.readTree(own.body());
            assertThat(body.path("truncated").asBoolean()).isTrue();
            assertThat(body.path("steps")).hasSize(SubtaskSteps.MAX_STEPS);
            assertThat(body.path("steps").get(0).path("purpose").isNull()).as(body.path("steps").get(0).toString()).isTrue();
            assertThat(others.statusCode()).isEqualTo(404);
            assertThat(get(mom, "/result").statusCode()).isEqualTo(404);
            JsonNode latest = json.readTree(get(dad, "/steps?last=3").body());
            assertThat(latest.path("truncated").asBoolean()).isTrue();
            assertThat(latest.path("steps")).hasSize(3);
            assertThat(json.readTree(get(dad, "/steps?last=999").body()).path("steps")).hasSize(20);
        } finally {
            people.delete(momAccess);
        }
    }


    private HttpResponse<String> get(AppUser user, String suffix) throws Exception {
        Instant now = Instant.now();
        String jwt = Jwts.builder().subject(user.email()).issuedAt(Date.from(now)).expiration(Date.from(now.plusSeconds(600)))
            .signWith(Keys.hmacShaKeyFor("test-secret-test-secret-test-secret-test-secret".getBytes(StandardCharsets.UTF_8))).compact();
        return client.send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/v1/chat/conversations/"
            + conversation.publicId() + "/works/" + line.workId() + "/subtasks/" + line.id() + suffix))
            .header("Authorization", "Bearer " + jwt).GET().build(), HttpResponse.BodyHandlers.ofString());
    }


    /** 사건을 받는 쪽과 같은 순서로 도구 끝 사건을 남긴다. */
    private ExecutionEvent completed(String tool, String callId, int sequence) {
        RunEvent event = new RunEvent(RunEventKind.TOOL_COMPLETED, null, tool, null, null, false, null, null, null, null, null, null,
            null, null, null, null, null, callId);
        ExecutionEvent built = recorder.record(run, event, sequence);
        events.save(built);
        recorder.saved(run, built);
        return built;
    }


    private void toolCall(int sequence, String tool, String callId, String target, String result, Long durationMs) {
        events.save(ExecutionEvent.builder().executionId(run.id()).sequence(sequence).eventType(ExecutionEventType.TOOL_STARTED)
            .toolName(tool).toolCallId(callId).detail(target).occurredAt(Instant.now()).build());
        events.save(ExecutionEvent.builder().executionId(run.id()).sequence(sequence + 1).eventType(ExecutionEventType.TOOL_COMPLETED)
            .toolName(tool).toolCallId(callId).detail(result).durationMs(durationMs).occurredAt(Instant.now()).build());
    }


    private void attachRunToLine() {
        jdbc.update("UPDATE agent_execution SET subtask_id = ? WHERE id = ?", line.id(), run.id());
    }


    private DelegatedSubtask subtask(Conversation of) {
        DelegatedSubtask row = subtasks.save(DelegatedSubtask.waiting(
            null, 0, "purpose-" + UUID.randomUUID(), dad.id(), of.id(), run.id(), null, agent.id(), "프로필 고치기", "지시",
            List.of(), "fos-" + UUID.randomUUID(), null, Instant.now()));
        jdbc.update("UPDATE delegated_subtask SET work_id = id WHERE id = ?", row.id());
        return subtasks.findById(row.id()).orElseThrow();
    }


    private JsonNode call(String tool, String callId, ObjectNode arguments) throws Exception {
        arguments.set("_fos_ctx", McpCallSigner.context(token, tool, root, root, callId));
        ObjectNode request = json.createObjectNode().put("jsonrpc", "2.0").put("id", 1).put("method", "tools/call");
        request.putObject("params").put("name", tool).set("arguments", arguments);
        HttpResponse<String> response = client.send(
            HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/mcp"))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(request.toString()))
                .build(),
            HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        return json.readTree(response.body());
    }


    private void clean() {
        jdbc.update("DELETE FROM user_browser");
        jdbc.update("DELETE FROM execution_event WHERE execution_id IN (SELECT id FROM agent_execution WHERE profile_name = ?)", PROFILE);
        jdbc.update("DELETE FROM delegated_subtask WHERE conversation_id IN (SELECT id FROM conversation WHERE title = ?)", TITLE);
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        jdbc.update("DELETE FROM conversation WHERE title = ?", TITLE);
        jdbc.update("DELETE FROM agent WHERE hermes_profile = ?", PROFILE);
        jdbc.update("DELETE FROM app_user WHERE email LIKE 'purpose-%@example.com'");
    }


    private static CurrentUser current(AppUser user) {
        return new CurrentUser(user.id(), user.email(), user.displayName(), user.groupId(), user.role());
    }
}
