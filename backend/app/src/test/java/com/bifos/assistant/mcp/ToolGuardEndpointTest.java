package com.bifos.assistant.mcp;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.chat.conversation.domain.Conversation;
import com.bifos.assistant.chat.conversation.infra.ConversationRepository;
import com.bifos.assistant.mcp.application.AgentTokenService;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.model.domain.type.ModelTier;
import com.bifos.assistant.orchestration.trace.application.RunWorkLogs;
import com.bifos.assistant.orchestration.trace.domain.entity.HermesSessionBinding;
import com.bifos.assistant.orchestration.trace.infra.repository.HermesSessionBindingRepository;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.infra.repository.ProactiveCheckRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.InternalResponseContract;
import com.bifos.assistant.usage.execution.application.ExecutionRecorder;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.application.dto.ExecutionAdmission;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.domain.type.QuotaScope;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.user.domain.AppUser;
import com.bifos.assistant.user.infra.AppUserRepository;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * 실제 HTTP 경계에서 도구 판정 경로의 인증과 판정 순서를 확인한다(ADR-20261105 / event-watch).
 *
 * <p>판정 순서는 {@code docs/features/proactive/proactive/design.md} 의 「사건 실행의 도구 판정」 이다. 서명은 운영 코드가 아니라 이 시험이
 * {@code hermes/plugins/fos-ctx/README.md} 의 「도구 판정」 표대로 따로 계산한다.
 */
@BackendIntegrationTest
class ToolGuardEndpointTest {
    private static final String PATH = "/internal/hermes/tool-guard";
    private static final String PROFILE = "tool-guard-main";
    private static final Instant NOW = Instant.parse("2026-11-05T00:00:00Z");
    /** `hermes/plugins/fos-ctx/tests/test_fos_ctx.py` 의 `TOOL_GUARD_VECTOR_SIG` 와 같은 확인 값이다. */
    private static final String VECTOR_SIG = "86882b9f368c2edc9d538289b80f0568599e145642f89b357d5e1d2fefe17273";

    @LocalServerPort
    int port;

    @Autowired
    AgentTokenService tokens;

    @Autowired
    AppUserRepository users;

    @Autowired
    AgentRepository agents;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionRecorder recorder;

    @Autowired
    LoginJudgeExecutions judges;

    @Autowired
    ConversationRepository conversations;

    @Autowired
    ProactiveCheckRepository checks;

    @Autowired
    HermesSessionBindingRepository bindings;

    @Autowired
    JdbcTemplate jdbc;

    private final HttpClient client = HttpClient.newHttpClient();
    private final JsonMapper json = JsonMapper.builder().build();
    private String token;
    private AppUser owner;
    private Agent agent;


    @BeforeEach
    void setUp() {
        clear();
        owner = users.save(AppUser.of("guard-owner@example.com", "주인", 1L, UserRole.MEMBER));
        agent = agents.save(Agent.of(
            "bifos-" + UUID.randomUUID(),
            "메인 에이전트",
            PROFILE,
            "http://localhost",
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            owner.id()));
        token = tokens.issue(PROFILE, "main").rawToken();
    }


    /** 도는 것으로 남은 하루 정리 줄이 있으면 뒤에 도는 테스트의 하루 정리가 열리지 않는다. */
    @AfterEach
    void clear() {
        String ofProfile = "(SELECT id FROM agent WHERE hermes_profile = ?)";
        jdbc.update("DELETE FROM proactive_check WHERE agent_id IN " + ofProfile, PROFILE);
        McpCallSigner.clearRuns(jdbc, List.of(PROFILE));
        jdbc.update("DELETE FROM conversation WHERE agent_id IN " + ofProfile, PROFILE);
        jdbc.update("DELETE FROM agent WHERE hermes_profile = ?", PROFILE);
        jdbc.update("DELETE FROM agent_token WHERE profile_name = ?", PROFILE);
        jdbc.update("DELETE FROM app_user WHERE email = ?", "guard-owner@example.com");
    }


    @Test
    @DisplayName("서명 확인 값이 fos-ctx 시험과 같다")
    void signatureMatchesPluginVector() {
        String key = "2ce07fe9da9032a6ba2d14ea44adf290f530110a4b5d2ed67bb72384342abf8b";
        assertThat(hmac(key, String.join("\n", "v1-tool-guard", "terminal", "fos-root-1", "fos-session-1", "call_1")))
            .isEqualTo(VECTOR_SIG);
    }


    @Test
    @DisplayName("사건 살펴보기 turn 은 셸, 위임과 화면 조작을 압축 교체 session 에서도 허용하고 되묻기는 막는다")
    void eventCheckTurnAllowsTools() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        Conversation check = checkConversation(root);
        AgentExecution turn = running(root, check.id(), null);
        checkRow(check.id(), CheckTrigger.EVENT, turn.id());

        assertAllowed(ask("terminal", root, root));
        assertAllowed(ask("write_file", root, "compressed-" + UUID.randomUUID()));
        assertAllowed(ask("browser_click", root, root));
        assertAllowed(ask("delegate_task", root, "compressed-" + UUID.randomUUID()));
        assertBlocked(ask("clarify", root, root), "사람이 없는 실행");
    }


    @Test
    @DisplayName("개인 지식 처음 채우기 turn 은 셸과 파일 쓰기를 허용한다")
    void knowledgeSeedTurnAllowsShellTools() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        Conversation check = checkConversation(root);
        AgentExecution turn = running(root, check.id(), null);
        checkRow(check.id(), CheckTrigger.KNOWLEDGE_SEED, turn.id());

        assertAllowed(ask("terminal", root, root));
        assertAllowed(ask("write_file", root, root));
    }


    @Test
    @DisplayName("프로필 처음 나누기 turn 은 셸, 내장 도구와 웹 검색 등 외부 도구를 모두 막는다")
    void profileSeedTurnIsBlocked() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        Conversation check = checkConversation(root);
        AgentExecution turn = running(root, check.id(), null);
        checkRow(check.id(), CheckTrigger.PROFILE_SEED, turn.id());

        for (String tool : List.of("terminal", "browser_click", "vision_analyze")) {
            assertBlocked(ask(tool, root, root), "프로필을 나누는 실행");
        }
        for (String tool : List.of("web_search", "web_extract", "vision_analyze")) {
            assertBlocked(askOutward(tool, root, root), "프로필을 나누는 실행");
        }
    }


    @Test
    @DisplayName("신원까지 정리하는 하루 정리 실행은 셸과 웹 검색을 허용한다")
    void memoryOrganizeAllowsTools() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        Conversation room = checkConversation(root);
        AgentExecution turn = running(root, room.id(), null);
        ProactiveCheck check = ProactiveCheck.started(owner.id(), agent.id(), room.id(), CheckTrigger.MEMORY_ORGANIZE, false, NOW);
        check.recordTargetCollections(List.of("identity", "knowledge"));
        check.attachRoot(turn.id(), root);
        checks.save(check);

        assertAllowed(ask("terminal", root, root));
        assertAllowed(askOutward("web_search", root, root));
    }


    @Test
    @DisplayName("사건 살펴보기, 아침 브리핑, 보통 대화의 web_search 는 지금처럼 allow 이다")
    void outwardSafeToolAllowedOutsideMemoryJobs() throws Exception {
        for (CheckTrigger trigger : List.of(CheckTrigger.EVENT, CheckTrigger.BRIEFING)) {
            String root = "fos-" + UUID.randomUUID();
            Conversation check = checkConversation(root);
            AgentExecution turn = running(root, check.id(), null);
            checkRow(check.id(), trigger, turn.id());

            assertAllowed(askOutward("web_search", root, root));
            assertAllowed(askOutward("web_extract", root, root));
            assertAllowed(askOutward("vision_analyze", root, root));
        }
        String plain = "fos-" + UUID.randomUUID();
        running(plain, checkConversation(plain).id(), null);
        assertAllowed(askOutward("web_search", plain, plain));
    }


    @Test
    @DisplayName("로컬 이미지 읽기는 사건 살펴보기와 아침 브리핑 트리에서도 허용한다")
    void localVisionKeepsTreeJudgement() throws Exception {
        for (CheckTrigger trigger : List.of(CheckTrigger.EVENT, CheckTrigger.BRIEFING)) {
            String root = "fos-" + UUID.randomUUID();
            Conversation check = checkConversation(root);
            AgentExecution turn = running(root, check.id(), null);
            checkRow(check.id(), trigger, turn.id());

            assertAllowed(ask("vision_analyze", root, root));
        }
    }


    @Test
    @DisplayName("실행을 풀지 못한 session 의 web_search 는 그 profile 에서 하루 정리가 돌 때만 block 이다")
    void unresolvedOutwardToolBlockedOnlyWhileOrganizing() throws Exception {
        String unknown = "unknown-" + UUID.randomUUID();
        assertAllowed(askOutward("web_search", unknown, unknown));

        String root = "fos-" + UUID.randomUUID();
        Conversation check = checkConversation(root);
        AgentExecution turn = running(root, check.id(), null);
        checkRow(check.id(), CheckTrigger.MEMORY_ORGANIZE, turn.id());

        assertBlocked(askOutward("web_search", unknown, unknown), "실행 맥락");
    }


    @Test
    @DisplayName("사건 살펴보기 트리에 등록된 자식 session 도 셸과 브라우저를 허용한다")
    void registeredChildOfEventTreeAllowsTools() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        Conversation check = checkConversation(root);
        AgentExecution turn = running(root, check.id(), null);
        checkRow(check.id(), CheckTrigger.EVENT, turn.id());
        String child = "child-" + UUID.randomUUID();
        bindings.saveAndFlush(HermesSessionBinding.of(PROFILE, child, turn, root, root));

        assertAllowed(ask("write_file", root, child));
        assertAllowed(ask("browser_click", root, child));
    }


    @Test
    @DisplayName("기본 대화에서 도는 아침 브리핑 turn 과 전문 에이전트는 셸과 브라우저를 허용한다")
    void briefingTreeAllowsTools() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        Conversation room = conversations.save(roomOf(root));
        AgentExecution turn = running(root, room.id(), null);
        checkRow(room.id(), CheckTrigger.BRIEFING, turn.id());
        String child = "child-" + UUID.randomUUID();
        bindings.saveAndFlush(HermesSessionBinding.of(PROFILE, child, turn, root, root));

        assertAllowed(ask("terminal", root, root));
        assertAllowed(ask("browser_click", root, child));
    }


    @Test
    @DisplayName("비서 제안 turn 과 맡긴 실행은 셸, 브라우저, 위임, 웹 검색과 페이지 읽기를 허용하고 되묻기는 막는다")
    void suggestTreeAllowsTools() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        Conversation check = checkConversation(root);
        AgentExecution turn = running(root, check.id(), null);
        checkRow(check.id(), CheckTrigger.TASK_SUGGEST, turn.id());
        String child = "child-" + UUID.randomUUID();
        bindings.saveAndFlush(HermesSessionBinding.of(PROFILE, child, turn, root, root));

        assertAllowed(ask("terminal", root, root));
        assertAllowed(ask("delegate_task", root, root));
        assertAllowed(ask("browser_click", root, child));
        for (String tool : List.of("web_search", "web_extract", "vision_analyze")) {
            assertAllowed(askOutward(tool, root, root));
            assertAllowed(askOutward(tool, root, child));
        }
        String unknown = "unknown-" + UUID.randomUUID();
        assertAllowed(askOutward("web_search", unknown, unknown));
        assertBlocked(ask("clarify", root, child), "사람이 없는 실행");
    }


    @Test
    @DisplayName("로그인 판단 실행은 도는 동안 일반 도구를 허용하고 끝난 session 은 막는다")
    void loginJudgeSessionAllowsWhileRunning() throws Exception {
        String root = "login-judge-" + UUID.randomUUID();
        AgentExecution judge = running(root, null, null);
        jdbc.update("UPDATE agent_execution SET login_judge = TRUE WHERE id = ?", judge.id());

        assertAllowed(ask("browser_navigate", root, root));
        jdbc.update("UPDATE agent_execution SET status = 'FAILED' WHERE id = ?", judge.id());
        assertBlocked(ask("browser_navigate", root, root), "판단 실행은 이미 끝나거나");
        assertBlocked(ask("delegate_task", root, "compressed-" + UUID.randomUUID()), "판단 실행은 이미 끝나거나");
    }


    @Test
    @DisplayName("돈 판단 실행의 내장 도구와 바깥 도구는 도는 동안과 끝난 뒤 모두 거절한다")
    void moneyJudgeSessionBlocksEveryTool() throws Exception {
        String root = "money-judge-" + UUID.randomUUID();
        AgentExecution judge = running(root, null, null);
        judges.markJudge(judge.id());

        for (String tool : List.of("browser_navigate", "terminal", "delegate_task", "read_file")) {
            assertBlocked(ask(tool, root, root), "도구를 쓸 수 없다");
        }
        for (String tool : List.of("web_search", "web_extract", "vision_analyze")) {
            assertBlocked(askOutward(tool, root, root), "도구를 쓸 수 없다");
        }
        assertBlocked(ask("browser_navigate", root, "child-" + UUID.randomUUID()), "도구를 쓸 수 없다");

        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", judge.id());
        assertBlocked(ask("terminal", root, root), "도구를 쓸 수 없다");
        assertBlocked(askOutward("web_search", root, root), "도구를 쓸 수 없다");
    }


    @Test
    @DisplayName("판단 실행과 그 자식의 셸 호출은 허용하되 인자를 작업 기록에 보존하지 않는다")
    void judgmentShellCallsDoNotPersistArguments() throws Exception {
        String root = "login-judge-" + UUID.randomUUID();
        AgentExecution judgment = running(root, null, null);
        judges.markJudge(judgment.id());
        String child = "child-" + UUID.randomUUID();
        bindings.saveAndFlush(HermesSessionBinding.of(PROFILE, child, judgment, root, root));
        String args = "{\"command\":\"echo 가상의 판단 입력\"}";

        assertAllowed(send(token, body("terminal", root, root, "call_" + UUID.randomUUID(), args).toString()));
        assertAllowed(send(token, body("execute_code", root, child, "call_" + UUID.randomUUID(), args).toString()));
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_log WHERE execution_id = ?", Long.class, judgment.id())).isZero();

        jdbc.update("UPDATE agent_execution SET status = 'FAILED' WHERE id = ?", judgment.id());
        assertBlocked(send(token, body("terminal", root, child, "call_" + UUID.randomUUID(), args).toString()), "판단 실행은 이미 끝나거나");
        assertThat(jdbc.queryForObject("SELECT COUNT(*) FROM work_log WHERE execution_id = ?", Long.class, judgment.id())).isZero();
    }


    @Test
    @DisplayName("답 중 글 판단이 도는 사이 원래 실행을 중지하면 판단 session 의 도구도 거절한다")
    void midTurnJudgeCannotUseToolsAfterOriginCancelled() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        AgentExecution origin = running(root, null, null);
        String session = "mid-turn-judge-" + UUID.randomUUID();
        AgentExecution judgment = running(session, null, origin.id());
        jdbc.update("UPDATE agent_execution SET login_judge = TRUE WHERE id = ?", judgment.id());

        assertAllowed(ask("browser_navigate", session, session));
        jdbc.update("UPDATE agent_execution SET status = 'CANCELLED' WHERE id = ?", origin.id());
        assertBlocked(ask("browser_navigate", session, session), "원래 실행이 중지되어");
    }


    @Test
    @DisplayName("아침 브리핑의 로그인 판단도 원래 트리처럼 일반 도구를 허용하고 되묻기와 중지 뒤 호출을 거절한다")
    void loginJudgeFollowsUnattendedOriginTree() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        Conversation room = conversations.save(roomOf(root));
        AgentExecution origin = running(root, room.id(), null);
        checkRow(room.id(), CheckTrigger.BRIEFING, origin.id());
        String session = "login-judge-" + UUID.randomUUID();
        AgentExecution judgment = running(session, null, origin.id());
        jdbc.update("UPDATE agent_execution SET login_judge = TRUE, parent_execution_id = ? WHERE id = ?", origin.id(), judgment.id());

        assertAllowed(ask("browser_click", session, session));
        assertBlocked(ask("clarify", session, session), "사람이 없는 실행");
        jdbc.update("UPDATE agent_execution SET status = 'CANCELLED' WHERE id = ?", origin.id());
        assertBlocked(ask("browser_click", session, session), "원래 실행이 중지되어");
    }


    @Test
    @DisplayName("품질 평가의 실행이 부른 판단은 공용 계정으로 돌아도 평가로 적어 하루 한도에서 뺀다")
    void judgmentInheritsEvaluationFromParent() {
        String root = "fos-" + UUID.randomUUID();
        Conversation room = conversations.save(roomOf(root));
        AgentExecution turn = running(root, room.id(), null);
        jdbc.update("UPDATE agent_execution SET quota_scope = 'EVALUATION' WHERE id = ?", turn.id());
        AgentExecution parent = executions.findById(turn.id()).orElseThrow();
        CurrentUser user = new CurrentUser(owner.id(), owner.email(), owner.displayName(), owner.groupId(), owner.role());

        AgentExecution judgment = recorder.startJudgment(user, agent, ModelChoice.defaults(), ModelTier.INSTANT, "login-judge-" + UUID.randomUUID(),
            ExecutionAdmission.CHILD, parent, QuotaScope.SHARED);

        assertThat(executions.findById(judgment.id()).orElseThrow().quotaScope()).isEqualTo(QuotaScope.EVALUATION);
    }


    @Test
    @DisplayName("하위 작업의 로그인 판단은 실제 시작 경로로 부모와 루트를 잇고 사람 없는 실행과 부모 중지의 도구 제한을 따른다")
    void loginJudgmentRecordsTreeButDoesNotJoinSubtask() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        Conversation room = conversations.save(roomOf(root));
        AgentExecution turn = running(root, room.id(), null);
        jdbc.update("UPDATE agent_execution SET unattended = TRUE WHERE id = ?", turn.id());
        AgentExecution parent = running("child-" + UUID.randomUUID(), null, turn.id());
        jdbc.update("UPDATE agent_execution SET parent_execution_id = ?, subtask_id = ? WHERE id = ?", turn.id(), 123L, parent.id());
        parent = executions.findById(parent.id()).orElseThrow();
        CurrentUser user = new CurrentUser(owner.id(), owner.email(), owner.displayName(), owner.groupId(), owner.role());
        String session = "login-judge-" + UUID.randomUUID();

        AgentExecution judgment = recorder.startJudgment(user, agent, ModelChoice.defaults(), ModelTier.INSTANT, session, ExecutionAdmission.CHILD, parent,
            QuotaScope.SHARED);
        judges.markJudge(judgment.id());
        AgentExecution stored = executions.findById(judgment.id()).orElseThrow();

        assertThat(stored.parentExecutionId()).isEqualTo(parent.id());
        assertThat(stored.rootExecutionId()).isEqualTo(turn.id());
        assertThat(stored.subtaskId()).isNull();
        assertThat(stored.quotaScope()).isEqualTo(QuotaScope.SHARED);
        assertAllowed(ask("delegate_task", session, session));
        assertBlocked(ask("clarify", session, session), "사람이 없는 실행");
        assertAllowed(ask("browser_navigate", session, session));
        jdbc.update("UPDATE agent_execution SET status = 'CANCELLED' WHERE id = ?", parent.id());
        assertThat(executions.findById(turn.id()).orElseThrow().status()).isEqualTo(ExecutionStatus.RUNNING);
        assertBlocked(ask("browser_navigate", session, session), "원래 실행이 중지되어");
    }


    @Test
    @DisplayName("같은 에이전트의 보통 대화와 그 압축 교체 session 은 allow 이다")
    void normalConversationIsAllowed() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        Conversation normal = conversations.save(Conversation.startedBy(owner.id(), "보통 대화", agent.id(), NOW));
        running(root, normal.id(), null);
        // 같은 profile 에서 사건 살펴보기가 돌아도 보통 대화는 그 실행의 판정을 따른다.
        String eventRoot = "fos-" + UUID.randomUUID();
        Conversation check = checkConversation(eventRoot);
        checkRow(check.id(), CheckTrigger.EVENT, running(eventRoot, check.id(), null).id());

        assertAllowed(ask("terminal", root, root));
        assertAllowed(ask("execute_code", root, "compressed-" + UUID.randomUUID()));
    }


    @Test
    @DisplayName("단추 살펴보기와 점검 대화의 사용자 turn 은 allow 이다")
    void manualCheckAndUserTurnAreAllowed() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        Conversation check = checkConversation(root);
        AgentExecution manual = running(root, check.id(), null);
        checkRow(check.id(), CheckTrigger.MANUAL, manual.id());

        assertAllowed(ask("terminal", root, root));
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", manual.id());
        running(root, check.id(), null);
        assertAllowed(ask("terminal", root, "compressed-" + UUID.randomUUID()));
    }


    @Test
    @DisplayName("매일 깨우기 turn 과 그 turn 이 맡긴 하위 작업 실행의 셸, 파일, 코드 실행은 allow 이다")
    void scheduledCheckTreeAllowsShellTools() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        Conversation check = checkConversation(root);
        AgentExecution turn = running(root, check.id(), null);
        checkRow(check.id(), CheckTrigger.SCHEDULED, turn.id());
        jdbc.update("UPDATE agent_execution SET unattended = true WHERE id = ?", turn.id());
        String subtaskRoot = "fos-" + UUID.randomUUID();
        running(subtaskRoot, check.id(), turn.id());

        assertAllowed(ask("terminal", root, root));
        assertAllowed(ask("write_file", root, root));
        assertAllowed(ask("execute_code", root, root));
        assertAllowed(ask("terminal", subtaskRoot, subtaskRoot));
        assertAllowed(ask("write_file", subtaskRoot, subtaskRoot));
        // 하위 작업도 사람이 없는 실행의 되묻기 경계를 따른다.
        assertAllowed(ask("image_generate", subtaskRoot, subtaskRoot));
        assertBlocked(ask("clarify", subtaskRoot, subtaskRoot), "사람이 없는 실행");
    }


    @ParameterizedTest(name = "하위 작업={0}")
    @ValueSource(booleans = {true, false})
    @DisplayName("사람이 시작한 일을 맡은 실행이 내장 도구로 되물으면 막고, 사용자에게 카드가 가는 질문 도구를 쓰라고 알린다")
    void delegatedRunIsToldToUseAskUser(boolean subtask) throws Exception {
        String root = "fos-" + UUID.randomUUID();
        Conversation room = conversations.save(roomOf(root));
        AgentExecution turn = running(root, room.id(), null);
        String childRoot = "fos-" + UUID.randomUUID();
        AgentExecution child = running(childRoot, room.id(), turn.id());
        jdbc.update("UPDATE agent_execution SET parent_execution_id = ?, " + (subtask ? "subtask_id = 123" : "delegation_key = 'ask-key'") + " WHERE id = ?",
            turn.id(), child.id());

        assertBlocked(ask("clarify", childRoot, childRoot), "ask_user(mcp__fos_assistant__ask_user)로 묻는다");
        assertAllowed(ask("terminal", childRoot, childRoot));
        assertAllowed(ask("clarify", root, root));
    }


    @Test
    @DisplayName("사건 살펴보기가 맡긴 하위 실행도 셸과 화면 조작을 허용한다")
    void eventCheckSubtaskAllowsTools() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        Conversation check = checkConversation(root);
        AgentExecution turn = running(root, check.id(), null);
        checkRow(check.id(), CheckTrigger.EVENT, turn.id());
        String subtaskRoot = "fos-" + UUID.randomUUID();
        running(subtaskRoot, check.id(), turn.id());

        assertAllowed(ask("terminal", subtaskRoot, subtaskRoot));
        assertAllowed(ask("write_file", subtaskRoot, subtaskRoot));
        assertAllowed(ask("browser_click", subtaskRoot, subtaskRoot));
    }


    @Test
    @DisplayName("사람이 없는 실행과 맡긴 자식도 그림 만들기와 위임은 허용하고 되묻기는 막는다")
    void imageGenerationAllowedInUnattendedTree() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        Conversation scheduled = conversations.save(Conversation.startedBy(owner.id(), "예약 작업", agent.id(), NOW));
        AgentExecution turn = running(root, scheduled.id(), null);
        jdbc.update("UPDATE agent_execution SET unattended = true WHERE id = ?", turn.id());
        String child = "child-" + UUID.randomUUID();
        AgentExecution delegated = running("fos-" + UUID.randomUUID(), scheduled.id(), turn.id());
        bindings.saveAndFlush(HermesSessionBinding.of(PROFILE, child, delegated, root, root));

        assertAllowed(ask("image_generate", root, root));
        assertAllowed(ask("image_generate", root, child));
        assertAllowed(ask("terminal", root, root));
        assertAllowed(ask("delegate_task", root, root));
        assertBlocked(ask("clarify", root, child), "사람이 없는 실행");
    }


    @Test
    @DisplayName("같은 대화라도 사람이 보낸 메시지의 turn 에서는 그림 만들기가 allow 이다")
    void imageGenerationIsAllowedInAttendedTurn() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        Conversation scheduled = conversations.save(Conversation.startedBy(owner.id(), "예약 작업", agent.id(), NOW));
        AgentExecution unattended = running(root, scheduled.id(), null);
        jdbc.update("UPDATE agent_execution SET unattended = true WHERE id = ?", unattended.id());
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", unattended.id());
        running(root, scheduled.id(), null);

        assertAllowed(ask("image_generate", root, root));
        assertAllowed(ask("clarify", root, root));
    }


    @Test
    @DisplayName("점검 대화의 session 인데 도는 실행이 없으면 block 이다")
    void checkConversationWithoutRunningExecutionIsBlocked() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        Conversation check = checkConversation(root);
        AgentExecution ended = running(root, check.id(), null);
        checkRow(check.id(), CheckTrigger.EVENT, ended.id());
        jdbc.update("UPDATE agent_execution SET status = 'SUCCEEDED' WHERE id = ?", ended.id());

        assertBlocked(ask("terminal", root, "late-child-" + UUID.randomUUID()), "실행 맥락");
        assertBlocked(ask("terminal", root, root), "실행 맥락");
    }


    @Test
    @DisplayName("모르는 session 은 사건 살펴보기 중에는 허용하고 기억 정리나 프로필 처음 나누기 중에는 거절한다")
    void unknownSessionIsBlockedOnlyWhileMemoryIsolationRuns() throws Exception {
        String unknown = "discord-" + UUID.randomUUID();
        assertAllowed(ask("terminal", unknown, unknown));

        String root = "fos-" + UUID.randomUUID();
        Conversation check = checkConversation(root);
        checkRow(check.id(), CheckTrigger.EVENT, running(root, check.id(), null).id());
        assertAllowed(ask("terminal", unknown, unknown));

        for (CheckTrigger trigger : List.of(CheckTrigger.MEMORY_ORGANIZE, CheckTrigger.PROFILE_SEED)) {
            String memoryRoot = "fos-" + UUID.randomUUID();
            Conversation memory = checkConversation(memoryRoot);
            AgentExecution execution = running(memoryRoot, memory.id(), null);
            checkRow(memory.id(), trigger, execution.id());
            assertBlocked(ask("terminal", unknown, unknown), "실행 맥락");
            jdbc.update("UPDATE proactive_check SET status = ? WHERE root_execution_id = ?", "SUCCEEDED", execution.id());
            assertAllowed(ask("terminal", unknown, unknown));
        }
    }


    @Test
    @DisplayName("등록의 루트가 서명한 루트와 다르면 block 이다")
    void registeredRootMismatchIsBlocked() throws Exception {
        String root = "fos-" + UUID.randomUUID();
        Conversation normal = conversations.save(Conversation.startedBy(owner.id(), "보통 대화", agent.id(), NOW));
        AgentExecution turn = running(root, normal.id(), null);
        String child = "child-" + UUID.randomUUID();
        bindings.saveAndFlush(HermesSessionBinding.of(PROFILE, child, turn, root, root));

        assertBlocked(ask("terminal", "fos-other", child), "실행 맥락");
        assertAllowed(ask("terminal", root, child));
    }


    @Test
    @DisplayName("서명이 틀리거나 토큰이 없으면 403 이고 404 가 아니다")
    void rejectsWithoutNotFound() throws Exception {
        ObjectNode body = body("terminal", "fos-root", "fos-root");
        body.put("sig", "0".repeat(64));
        assertThat(send(token, body.toString()).statusCode()).isEqualTo(403);
        assertThat(send(token, "not json").statusCode()).isEqualTo(403);
        assertThat(send(null, body("terminal", "fos-root", "fos-root").toString()).statusCode())
            .isIn(401, 403)
            .isNotEqualTo(404);
    }


    private Conversation roomOf(String root) {
        Conversation conversation = Conversation.startedForRoom(owner.id(), "대화방", agent.id(), NOW);
        conversation.assignNewSession(root);
        return conversation;
    }


    private Conversation checkConversation(String root) {
        Conversation conversation = Conversation.startedForCheckRun(owner.id(), "점검", agent.id(), NOW);
        conversation.assignNewSession(root);
        return conversations.save(conversation);
    }


    private AgentExecution running(String root, Long conversationId, Long rootExecutionId) {
        return executions.save(AgentExecution.builder()
            .userId(owner.id())
            .agentId(agent.id())
            .conversationId(conversationId)
            .profileName(PROFILE)
            .hermesSessionId(root)
            .rootExecutionId(rootExecutionId)
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .startedAt(NOW)
            .build());
    }


    private void checkRow(Long conversationId, CheckTrigger trigger, Long rootExecutionId) {
        ProactiveCheck check = ProactiveCheck.started(owner.id(), agent.id(), conversationId, trigger, false, NOW);
        check.attachRoot(rootExecutionId, null);
        checks.save(check);
        jdbc.update("UPDATE agent_execution SET unattended = true WHERE id = ?", rootExecutionId);
    }


    private HttpResponse<String> ask(String tool, String root, String session) throws Exception {
        return send(token, body(tool, root, session).toString());
    }


    /** fos-ctx 가 안전 목록의 바깥 도구를 물을 때처럼 호출 번호에 바깥 도구 접두사를 붙여 서명한다. */
    private HttpResponse<String> askOutward(String tool, String root, String session) throws Exception {
        return send(token, body(tool, root, session, "outward:call_" + UUID.randomUUID()).toString());
    }


    private ObjectNode body(String tool, String root, String session) {
        return body(tool, root, session, "call_" + UUID.randomUUID());
    }


    /** 셸 계열 도구는 fos-ctx 처럼 인자를 함께 보내는 v2 질의로, 그 밖의 도구는 v1 질의로 만든다. */
    private ObjectNode body(String tool, String root, String session, String call) {
        return body(tool, root, session, call, "{}");
    }


    private ObjectNode body(String tool, String root, String session, String call, String args) {
        ObjectNode body = json.createObjectNode();
        body.put("root_session_id", root);
        body.put("session_id", session);
        body.put("tool_call_id", call);
        body.put("hermes_tool", tool);
        if (RunWorkLogs.SHELL_TOOLS.contains(tool)) {
            body.put("v", 2);
            body.put("args", args);
            body.put("sig", hmac(sha256(token), String.join("\n", "v2-tool-guard", tool, root, session, call, sha256(args), "", "")));
        } else {
            body.put("v", 1);
            body.put("sig", hmac(sha256(token), String.join("\n", "v1-tool-guard", tool, root, session, call)));
        }
        return body;
    }


    private HttpResponse<String> send(String bearer, String body) throws Exception {
        HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + PATH))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body));
        if (bearer != null) {
            request.header("Authorization", "Bearer " + bearer);
        }
        return InternalResponseContract.check(client.send(request.build(), HttpResponse.BodyHandlers.ofString()));
    }


    private void assertAllowed(HttpResponse<String> response) throws Exception {
        assertThat(response.statusCode()).as("응답: %s", response.body()).isEqualTo(200);
        assertThat(json.readTree(response.body()).path("decision").asString()).isEqualTo("allow");
    }


    private void assertBlocked(HttpResponse<String> response, String messagePart) throws Exception {
        assertThat(response.statusCode()).as("응답: %s", response.body()).isEqualTo(200);
        JsonNode answer = json.readTree(response.body());
        assertThat(answer.path("decision").asString()).isEqualTo("block");
        assertThat(answer.path("message").asString()).contains(messagePart);
    }


    private static String sha256(String text) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }


    private static String hmac(String key, String text) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key.getBytes(StandardCharsets.UTF_8), "HmacSHA256"));
            return HexFormat.of().formatHex(mac.doFinal(text.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }


    @Test
    @DisplayName("예약 작업이 시킨 쓰기를 읽는 판단은 도는 동안에도 웹 검색을 포함한 모든 도구가 막힌다")
    void directedWriteJudgeCannotUseTools() throws Exception {
        String session = RunSession.newDirectedWriteJudgeSession();
        AgentExecution judgment = running(session, null, null);
        judges.markJudge(judgment.id());

        for (String tool : List.of("browser_navigate", "delegate_task", "web_search")) {
            assertBlocked(ask(tool, session, session), "도구를 쓸 수 없다");
        }
        assertBlocked(ask("browser_navigate", session, "child-" + UUID.randomUUID()), "도구를 쓸 수 없다");
    }
}
