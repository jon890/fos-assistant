package com.bifos.assistant.usage;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.agent.domain.type.AgentVisibility;
import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.agent.domain.type.CredentialScope;
import com.bifos.assistant.agent.infra.AgentRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.application.ModelTraceWriter;
import com.bifos.assistant.usage.execution.application.ToolTraceRows;
import com.bifos.assistant.usage.execution.application.dto.ToolTrace;
import com.bifos.assistant.shared.domain.type.UserRole;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.usage.tree.application.dto.ExecutionEventView;
import com.bifos.assistant.usage.tree.application.dto.ExecutionNode;
import com.bifos.assistant.usage.tree.application.dto.ExecutionTree;
import com.bifos.assistant.usage.tree.application.dto.ModelCallView;
import com.bifos.assistant.usage.tree.application.ExecutionTreeService;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.pricing.domain.ExecutionCost;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import com.bifos.assistant.usage.execution.domain.ModelCallExtras;
import com.bifos.assistant.usage.execution.domain.ModelTraceFacts;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.domain.type.ReasoningEffortSource;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/** 실행 하나를 그 사건과 자식 실행까지 묶어 내는지 확인한다. */
@BackendIntegrationTest
class ExecutionTreeServiceTest {

    private static final Long OWNER_ID = 4_311L;
    private static final Long STRANGER_ID = 4_312L;

    /** 서비스가 올라가고 내려가는 길에 두는 상한이다. 값을 바꾸면 이 테스트가 함께 알려야 한다. */
    private static final int MAX_DEPTH = 8;

    @Autowired
    private ToolTraceRows toolTraceRows;

    @Autowired
    private ModelTraceWriter traces;

    @Autowired
    ExecutionTreeService trees;

    @Autowired
    AgentExecutionRepository executions;

    @Autowired
    ExecutionEventRepository events;

    @Autowired
    AgentRepository agents;

    @Autowired
    JdbcTemplate jdbc;

    private Agent agent;

    /** 어긋난 자료를 알리는 경고가 나갔는지 보려고 서비스의 로그를 받아 둔다. */
    private ListAppender<ILoggingEvent> logs;


    @BeforeEach
    void setUp() {
        logs = new ListAppender<>();
        logs.start();
        serviceLogger().addAppender(logs);
        agent = agents.findByCode("tree-dad")
            .orElseGet(() -> agents.save(Agent.of(
                "tree-dad",
                "트리 아빠",
                "tree-dad",
                "http://127.0.0.1:1/p/tree-dad",
                CostMode.SUBSCRIPTION,
                CredentialScope.SHARED_HOUSEHOLD,
                AgentVisibility.PRIVATE,
                OWNER_ID)));
    }


    @AfterEach
    void tearDown() {
        serviceLogger().detachAppender(logs);
        logs.stop();
        deleteOwnRows();
    }


    /** 데이터베이스를 함께 쓰는 다른 테스트의 줄은 건드리지 않고 이 테스트가 만든 줄만 지운다. */
    private void deleteOwnRows() {
        jdbc.update(
            "delete from execution_event where execution_id in (select id from agent_execution where user_id in (?, ?))",
            OWNER_ID, STRANGER_ID);
        jdbc.update("delete from agent_execution where user_id in (?, ?)", OWNER_ID, STRANGER_ID);
        List.of("tree-dad", "tree-career", "tree-gone")
            .forEach(code -> agents.findByCode(code).ifPresent(agents::delete));
    }


    private static Logger serviceLogger() {
        return (Logger)LoggerFactory.getLogger(ExecutionTreeService.class);
    }


    /** 어긋난 자료를 알린 경고만 고른다. */
    private List<String> warnings() {
        return logs.list.stream()
            .filter(event -> event.getLevel().toInt() >= Level.WARN_INT)
            .map(ILoggingEvent::getFormattedMessage)
            .toList();
    }


    @Test
    @DisplayName("사건은 순서대로 나오고 에이전트 이름이 붙는다")
    void eventsComeInOrderWithAgentNames() {
        AgentExecution execution = execution(OWNER_ID, null, null);
        event(execution, 3, ExecutionEventType.RUN_COMPLETED, null);
        event(execution, 1, ExecutionEventType.RUN_STARTED, null);
        event(execution, 2, ExecutionEventType.TOOL_STARTED, "fake-tool");

        ExecutionTree tree = trees.of(owner(), execution.id());

        assertThat(tree.truncated()).isFalse();
        assertThat(tree.root().executionId()).isEqualTo(execution.id());
        assertThat(tree.root().agentCode()).isEqualTo("tree-dad");
        assertThat(tree.root().agentName()).isEqualTo("트리 아빠");
        assertThat(tree.root().children()).isEmpty();
        assertThat(tree.root().events())
            .extracting(ExecutionEventView::sequence, ExecutionEventView::eventType)
            .containsExactly(tuple(1, "RUN_STARTED"), tuple(2, "TOOL_STARTED"), tuple(3, "RUN_COMPLETED"));
        assertThat(tree.root().events().get(1).toolName()).isEqualTo("fake-tool");
    }


    @Test
    @DisplayName("사건이 하나도 없는 실행도 오류 없이 나온다")
    void runWithoutAnyEventComesOutWithoutError() {
        AgentExecution execution = execution(OWNER_ID, null, null);

        ExecutionTree tree = trees.of(owner(), execution.id());

        assertThat(tree.root().events()).isEmpty();
        assertThat(tree.root().children()).isEmpty();
        assertThat(tree.truncated()).isFalse();
    }


    @Test
    @DisplayName("자식 실행은 children 에 담긴다")
    void childRunsAreInChildren() {
        AgentExecution root = execution(OWNER_ID, null, null);
        AgentExecution child = execution(OWNER_ID, root.id(), root.id());

        ExecutionTree tree = trees.of(owner(), root.id());

        assertThat(tree.root().children())
            .extracting(ExecutionNode::executionId)
            .containsExactly(child.id());
        assertThat(tree.truncated()).isFalse();
    }


    @Test
    @DisplayName("다른 에이전트에게 맡긴 자식만 delegated 가 참이다")
    void onlyDelegatedChildIsMarkedDelegated() {
        AgentExecution root = execution(OWNER_ID, null, null);
        AgentExecution plain = execution(OWNER_ID, root.id(), root.id());
        AgentExecution delegated = executions.save(AgentExecution.builder()
            .userId(OWNER_ID)
            .conversationId(7L)
            .agentId(agent.id())
            .parentExecutionId(root.id())
            .rootExecutionId(root.id())
            .profileName("tree-dad")
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING)
            .delegationKey("tree-delegated-" + root.id())
            .startedAt(Instant.now())
            .build());

        ExecutionTree tree = trees.of(owner(), root.id());

        assertThat(tree.root().delegated()).isFalse();
        assertThat(tree.root().children())
            .extracting(ExecutionNode::executionId, ExecutionNode::delegated)
            .containsExactlyInAnyOrder(tuple(plain.id(), false), tuple(delegated.id(), true));
    }


    @Test
    @DisplayName("맡기기 도구 사건에는 그 호출이 도는 동안 시작된 맡긴 자식의 에이전트 이름이 붙고, 거절돼 자식이 없는 호출에는 붙지 않는다")
    void delegateToolEventsCarryDelegatedAgentName() {
        Agent career = agents.findByCode("tree-career")
            .orElseGet(() -> agents.save(Agent.of(
                "tree-career", "트리 커리어", "tree-career", "http://127.0.0.1:1/p/tree-career", CostMode.SUBSCRIPTION,
                CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, OWNER_ID)));
        AgentExecution root = execution(OWNER_ID, null, null);
        Instant at = Instant.parse("2026-11-23T01:00:00Z");
        timedEvent(root, 1, ExecutionEventType.TOOL_STARTED, "mcp__fos__agent_delegate", at);
        timedEvent(root, 2, ExecutionEventType.TOOL_COMPLETED, "mcp__fos__agent_delegate", at.plusSeconds(1));
        timedEvent(root, 3, ExecutionEventType.TOOL_STARTED, "mcp__fos__agent_delegate", at.plusSeconds(10));
        timedEvent(root, 4, ExecutionEventType.TOOL_COMPLETED, "mcp__fos__agent_delegate", at.plusSeconds(12));
        timedEvent(root, 5, ExecutionEventType.TOOL_STARTED, "web_search", at.plusSeconds(13));
        executions.save(AgentExecution.builder()
            .userId(OWNER_ID)
            .conversationId(7L)
            .agentId(career.id())
            .parentExecutionId(root.id())
            .rootExecutionId(root.id())
            .profileName("tree-career")
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .delegationKey("tree-delegated-name-" + root.id())
            .startedAt(at.plusSeconds(11))
            .build());

        ExecutionTree tree = trees.of(owner(), root.id());

        assertThat(tree.root().events())
            .extracting(ExecutionEventView::sequence, ExecutionEventView::delegatedAgentName)
            .containsExactly(
                tuple(1, null), tuple(2, null), tuple(3, "트리 커리어"), tuple(4, "트리 커리어"), tuple(5, null));
    }


    @Test
    @DisplayName("거절된 맡기기 바로 뒤에 이어진 맡기기의 자식은 뒤 호출에만 이름이 붙고, 동시에 돈 호출은 어느 쪽인지 몰라 이름이 없다")
    void delegatedAgentNameOnlyWhenPairIsCertain() {
        Agent career = agents.findByCode("tree-career")
            .orElseGet(() -> agents.save(Agent.of(
                "tree-career", "트리 커리어", "tree-career", "http://127.0.0.1:1/p/tree-career", CostMode.SUBSCRIPTION,
                CredentialScope.SHARED_HOUSEHOLD, AgentVisibility.PRIVATE, OWNER_ID)));
        AgentExecution root = execution(OWNER_ID, null, null);
        Instant at = Instant.parse("2026-11-23T02:00:00Z");
        String delegate = "mcp__fos__agent_delegate";
        timedEvent(root, 1, ExecutionEventType.TOOL_STARTED, delegate, at);
        timedEvent(root, 2, ExecutionEventType.TOOL_COMPLETED, delegate, at.plusMillis(1_000));
        timedEvent(root, 3, ExecutionEventType.TOOL_STARTED, delegate, at.plusMillis(1_200));
        timedEvent(root, 4, ExecutionEventType.TOOL_COMPLETED, delegate, at.plusMillis(3_000));
        // 동시에 돈 두 호출과 그 사이에 시작한 자식 하나
        timedEvent(root, 5, ExecutionEventType.TOOL_STARTED, delegate, at.plusSeconds(10));
        timedEvent(root, 6, ExecutionEventType.TOOL_STARTED, delegate, at.plusSeconds(11));
        timedEvent(root, 7, ExecutionEventType.TOOL_COMPLETED, delegate, at.plusSeconds(13));
        timedEvent(root, 8, ExecutionEventType.TOOL_COMPLETED, delegate, at.plusSeconds(14));
        delegatedChild(root, career, "after-refusal", at.plusMillis(1_500));
        delegatedChild(root, career, "concurrent", at.plusMillis(12_000));

        ExecutionTree tree = trees.of(owner(), root.id());

        assertThat(tree.root().events())
            .extracting(ExecutionEventView::sequence, ExecutionEventView::delegatedAgentName)
            .containsExactly(
                tuple(1, null), tuple(2, null), tuple(3, "트리 커리어"), tuple(4, "트리 커리어"),
                tuple(5, null), tuple(6, null), tuple(7, null), tuple(8, null));
    }


    @Test
    @DisplayName("자식 실행의 에이전트 행이 없어도 트리가 나오고 그 노드의 에이전트 칸이 비어 있다")
    void treeComesOutWithEmptyAgentColumnWhenChildAgentRowIsMissing() {
        AgentExecution root = execution(OWNER_ID, null, null);
        Agent gone = agents.save(Agent.of(
            "tree-gone",
            "지운 아빠",
            "tree-gone",
            "http://127.0.0.1:1/p/tree-gone",
            CostMode.SUBSCRIPTION,
            CredentialScope.SHARED_HOUSEHOLD,
            AgentVisibility.PRIVATE,
            OWNER_ID));
        AgentExecution child = executions.save(AgentExecution.builder()
            .userId(OWNER_ID)
            .agentId(gone.id())
            .parentExecutionId(root.id())
            .rootExecutionId(root.id())
            .profileName("tree-gone")
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(Instant.now())
            .build());
        agents.deleteById(gone.id());

        ExecutionTree tree = trees.of(owner(), root.id());

        assertThat(tree.root().agentCode()).isEqualTo("tree-dad");
        assertThat(tree.root().children()).singleElement().satisfies(node -> {
            assertThat(node.executionId()).isEqualTo(child.id());
            assertThat(node.agentCode()).isNull();
            assertThat(node.agentName()).isNull();
        });
    }


    @Test
    @DisplayName("자식의 번호로 물어도 루트부터 나온다")
    void askingByChildIdStartsFromRoot() {
        AgentExecution root = execution(OWNER_ID, null, null);
        AgentExecution child = execution(OWNER_ID, root.id(), root.id());

        ExecutionTree tree = trees.of(owner(), child.id());

        assertThat(tree.root().executionId()).isEqualTo(root.id());
        assertThat(tree.root().children())
            .extracting(ExecutionNode::executionId)
            .containsExactly(child.id());
    }


    @Test
    @DisplayName("남의 실행 번호로 물으면 없는 것과 같은 오류다")
    void askingByOthersRunIdGivesSameErrorAsMissing() {
        AgentExecution other = execution(STRANGER_ID, null, null);

        assertThatThrownBy(() -> trees.of(owner(), other.id()))
            .isInstanceOf(ApiException.class)
            .extracting(failure -> ((ApiException)failure).code())
            .isEqualTo(ErrorCode.EXECUTION_NOT_FOUND);
    }


    @Test
    @DisplayName("없는 실행 번호로 물어도 같은 오류다")
    void askingByMissingRunIdGivesSameError() {
        assertThatThrownBy(() -> trees.of(owner(), 9_999_999L))
            .isInstanceOf(ApiException.class)
            .extracting(failure -> ((ApiException)failure).code())
            .isEqualTo(ErrorCode.EXECUTION_NOT_FOUND);
    }


    @Test
    @DisplayName("루트를 찾아 올라가는 길이 순환이면 멈추고 트리가 잘렸다고 알린다")
    void stopsAndReportsTruncatedTreeWhenWalkUpToRootIsCyclic() {
        AgentExecution first = execution(OWNER_ID, null, null);
        AgentExecution second = execution(OWNER_ID, first.id(), null);
        pointParentTo(first, second);

        ExecutionTree tree = trees.of(owner(), first.id());

        assertThat(tree.truncated()).isTrue();
        // 잘린 것이 노드의 아래가 아니라 위쪽이라 노드에는 적지 않는다.
        assertThat(tree.root().truncated()).isFalse();
        assertThat(tree.root().executionId()).isIn(first.id(), second.id());
    }


    @Test
    @DisplayName("상한보다 깊은 트리는 상한까지만 내고 마지막 노드가 잘렸다고 알린다")
    void emitsTreeDeeperThanLimitOnlyToLimitAndFlagsLastNodeTruncated() {
        AgentExecution root = execution(OWNER_ID, null, null);
        List<Long> chain = new ArrayList<>(List.of(root.id()));
        for (int depth = 2; depth <= MAX_DEPTH + 1; depth++) {
            chain.add(
                execution(OWNER_ID, chain.get(chain.size() - 1), root.id()).id());
        }

        ExecutionTree tree = trees.of(owner(), root.id());

        List<Long> shown = new ArrayList<>();
        ExecutionNode node = tree.root();
        while (true) {
            shown.add(node.executionId());
            if (node.children().isEmpty()) {
                break;
            }
            node = node.children().get(0);
        }

        assertThat(shown).isEqualTo(chain.subList(0, MAX_DEPTH));
        assertThat(node.truncated()).isTrue();
        assertThat(tree.truncated()).isTrue();
        // 일부러 자른 것이므로 어긋난 자료로 알리지 않는다.
        assertThat(warnings()).isEmpty();
    }


    @Test
    @DisplayName("루트에 닿지 않는 실행은 트리에 넣지 않는다")
    void leavesRunNotReachingRootOutOfTree() {
        AgentExecution root = execution(OWNER_ID, null, null);
        AgentExecution child = execution(OWNER_ID, root.id(), root.id());
        AgentExecution orphan = execution(OWNER_ID, 9_999_999L, root.id());

        ExecutionTree tree = trees.of(owner(), root.id());

        assertThat(flatten(tree.root())).containsExactly(root.id(), child.id()).doesNotContain(orphan.id());
        assertThat(tree.truncated()).isFalse();
        assertThat(warnings()).singleElement().asString().contains(String.valueOf(orphan.id()));
    }


    @Test
    @DisplayName("MEMBER 역할에게는 공개한 도구와 도구가 아닌 사건의 detail 만 실린다")
    void memberGetsDetailOnlyOfPublicToolsAndNonToolEvents() {
        AgentExecution execution = executionWithToolAndSubagent();

        ExecutionTree tree = trees.of(ownerAs(UserRole.MEMBER), execution.id());

        assertThat(tree.root().events())
            .extracting(ExecutionEventView::eventType, ExecutionEventView::detail)
            .as("terminal 의 명령 원문은 비우고 검색어와 하위 에이전트 목표는 싣는다")
            .containsExactly(
                tuple("TOOL_STARTED", null),
                tuple("TOOL_STARTED", "제주 날씨"),
                tuple("SUBAGENT_STARTED", "숙소를 찾는다"));
        // 응답에서만 빼고 저장한 값은 그대로 둔다.
        assertThat(events.findByExecutionIdInOrderByExecutionIdAscSequenceAsc(List.of(execution.id())))
            .extracting(ExecutionEvent::detail)
            .containsExactly("python3 run.py", "제주 날씨", "숙소를 찾는다");
    }


    @Test
    @DisplayName("ADMIN 역할에게는 도구의 명령 원문이 그대로 실린다")
    void adminGetsToolCommandTextAsIs() {
        AgentExecution execution = executionWithToolAndSubagent();

        ExecutionTree tree = trees.of(ownerAs(UserRole.ADMIN), execution.id());

        assertThat(tree.root().events())
            .extracting(ExecutionEventView::detail)
            .containsExactly("python3 run.py", "제주 날씨", "숙소를 찾는다");
        assertThat(tree.root().events()).extracting(ExecutionEventView::shownDetail).as("작업 과정 줄에는 관리자에게도 명령 원문을 보이지 않는다")
            .containsExactly(null, "제주 날씨", null);
    }


    @Test
    @DisplayName("실패한 도구의 오류 종류와 요약은 ADMIN 에게만 실리고 걸린 시간과 실패 표시는 MEMBER 에게도 실린다")
    void errorTraceOnlyForAdmin() {
        AgentExecution execution = execution(OWNER_ID, null, null);
        ExecutionEvent completed = ExecutionEvent.builder()
            .executionId(execution.id())
            .sequence(1)
            .eventType(ExecutionEventType.TOOL_COMPLETED)
            .toolName("terminal")
            .toolCallId("call_1")
            .failed(true)
            .occurredAt(Instant.now())
            .build();
        completed.recordToolTrace(1_200L, "tool_error", "명령을 찾지 못했다");
        events.save(completed);

        ExecutionEventView member = trees.of(ownerAs(UserRole.MEMBER), execution.id()).root().events().getFirst();
        ExecutionEventView admin = trees.of(ownerAs(UserRole.ADMIN), execution.id()).root().events().getFirst();

        assertThat(member.errorType()).isNull();
        assertThat(member.errorSummary()).isNull();
        assertThat(member.failed()).isTrue();
        assertThat(member.durationMs()).isEqualTo(1_200L);
        assertThat(admin.errorType()).isEqualTo("tool_error");
        assertThat(admin.errorSummary()).isEqualTo("명령을 찾지 못했다");
    }


    @Test
    @DisplayName("Control Plane 이 막은 도구 줄은 막혔다는 표시를 MEMBER 에게도 보내고 까닭 요약은 ADMIN 에게만 보낸다")
    void blockedToolMarkForMemberAndNoteForAdmin() {
        AgentExecution execution = execution(OWNER_ID, null, null);
        ExecutionEvent completed = ExecutionEvent.builder()
            .executionId(execution.id())
            .sequence(1)
            .eventType(ExecutionEventType.TOOL_COMPLETED)
            .toolName("mcp_naver_shopping_prepare_checkout")
            .toolCallId("call_1")
            .failed(true)
            .occurredAt(Instant.now())
            .build();
        completed.recordToolTrace(null, ExecutionEvent.BLOCKED_ERROR_TYPE, "연결 상태가 맞지 않아 막았다");
        ExecutionEvent failed = ExecutionEvent.builder()
            .executionId(execution.id())
            .sequence(2)
            .eventType(ExecutionEventType.TOOL_COMPLETED)
            .toolName("terminal")
            .toolCallId("call_2")
            .failed(true)
            .occurredAt(Instant.now())
            .build();
        failed.recordToolTrace(null, "tool_error", null);
        events.save(completed);
        events.save(failed);
        // 막은 뒤 plugin 이 같은 호출의 기록(blocked)을 보내도 막힌 줄의 두 칸은 그대로다.
        toolTraceRows.record(completed.id(),
            new ToolTrace("mcp_naver_shopping_prepare_checkout", 3L, "plugin_block", "[연결 도구 오류 글 가림]"));
        toolTraceRows.record(failed.id(), new ToolTrace("terminal", 3L, "tool_error", "명령이 없다"));

        List<ExecutionEventView> member = trees.of(ownerAs(UserRole.MEMBER), execution.id()).root().events();
        ExecutionEventView admin = trees.of(ownerAs(UserRole.ADMIN), execution.id()).root().events().getFirst();

        assertThat(member).extracting(ExecutionEventView::blocked).containsExactly(true, false);
        assertThat(member.getFirst().errorSummary()).isNull();
        assertThat(admin.blocked()).isTrue();
        assertThat(admin.errorSummary()).isEqualTo("연결 상태가 맞지 않아 막았다");
        assertThat(admin.durationMs()).isEqualTo(3L);
        assertThat(trees.of(ownerAs(UserRole.ADMIN), execution.id()).root().events().get(1).errorSummary())
            .isEqualTo("명령이 없다");
    }


    @Test
    @DisplayName("중계 도구 줄은 실제로 부른 도구 이름과 호출 id 를 MEMBER 에게도 보내고 인자는 보내지 않는다")
    void bridgeEventCarriesCalledToolNameForMember() {
        AgentExecution execution = execution(OWNER_ID, null, null);
        ExecutionEvent completed = ExecutionEvent.builder()
            .executionId(execution.id())
            .sequence(1)
            .eventType(ExecutionEventType.TOOL_COMPLETED)
            .toolName("tool_call")
            .toolCallId("call_1")
            .detail("{\"calls\":[{\"name\":\"x\"}]}")
            .failed(false)
            .occurredAt(Instant.now())
            .build();
        completed.recordCalledTool("mcp__fos_assistant__memory_read");
        events.save(completed);

        ExecutionEventView member = trees.of(ownerAs(UserRole.MEMBER), execution.id()).root().events().getFirst();

        assertThat(member.calledToolName()).isEqualTo("mcp__fos_assistant__memory_read");
        assertThat(member.toolCallId()).isEqualTo("call_1");
        assertThat(member.detail()).isNull();
    }


    @Test
    @DisplayName("MEMBER 역할의 노드에는 모델과 토큰과 금액과 시각 구간이 비고 걸린 시간과 단계는 남는다")
    void memberNodeHasNoModelTokensCostOrTimestampsButKeepsLatencyAndTier() {
        AgentExecution execution = detailedExecution();

        ExecutionNode node = trees.of(ownerAs(UserRole.MEMBER), execution.id()).root();

        assertThat(node.agentCode()).as("agentCode").isNull();
        assertThat(node.provider()).as("provider").isNull();
        assertThat(node.model()).as("model").isNull();
        assertThat(node.reasoningEffort()).as("reasoningEffort").isNull();
        assertThat(node.reasoningEffortSource()).as("reasoningEffortSource").isNull();
        assertThat(node.inputTokens()).as("inputTokens").isNull();
        assertThat(node.cachedInputTokens()).as("cachedInputTokens").isNull();
        assertThat(node.outputTokens()).as("outputTokens").isNull();
        assertThat(node.totalTokens()).as("totalTokens").isNull();
        assertThat(node.estimatedCostMicros()).as("estimatedCostMicros").isNull();
        assertThat(node.requestReceivedAt()).as("requestReceivedAt").isNull();
        assertThat(node.submittedAt()).as("submittedAt").isNull();
        assertThat(node.firstDeltaAt()).as("firstDeltaAt").isNull();
        assertThat(node.finishedAt()).as("finishedAt").isNull();
        // MEMBER 역할에게도 보이는 값은 남는다.
        assertThat(node.agentName()).isEqualTo("트리 아빠");
        assertThat(node.status()).isEqualTo("FAILED");
        assertThat(node.modelTier()).isEqualTo("DEEP");
        assertThat(node.latencyMs()).isEqualTo(1_234L);
        assertThat(node.startedAt()).isNotNull();
    }


    @Test
    @DisplayName("ADMIN 역할의 노드에는 모델과 토큰과 금액과 시각 구간이 그대로 실린다")
    void adminNodeKeepsModelTokensCostAndTimestamps() {
        AgentExecution execution = detailedExecution();

        ExecutionNode node = trees.of(ownerAs(UserRole.ADMIN), execution.id()).root();

        assertThat(node.agentCode()).isEqualTo("tree-dad");
        assertThat(node.provider()).isEqualTo("example-provider");
        assertThat(node.model()).isEqualTo("example-model-large");
        assertThat(node.reasoningEffort()).isEqualTo("high");
        assertThat(node.reasoningEffortSource()).isEqualTo("REQUESTED");
        assertThat(node.modelTier()).isEqualTo("DEEP");
        assertThat(node.inputTokens()).isEqualTo(100L);
        assertThat(node.cachedInputTokens()).isEqualTo(40L);
        assertThat(node.outputTokens()).isEqualTo(20L);
        assertThat(node.totalTokens()).isEqualTo(120L);
        assertThat(node.estimatedCostMicros()).isEqualTo(5_000L);
        assertThat(node.latencyMs()).isEqualTo(1_234L);
        assertThat(node.requestReceivedAt()).isEqualTo(STARTED_AT.minusMillis(50));
        assertThat(node.submittedAt()).isEqualTo(STARTED_AT.plusMillis(10));
        assertThat(node.firstDeltaAt()).isEqualTo(STARTED_AT.plusMillis(300));
        assertThat(node.startedAt()).isEqualTo(STARTED_AT);
        assertThat(node.finishedAt()).isEqualTo(STARTED_AT.plusMillis(1_234));
    }


    @Test
    @DisplayName("MEMBER 역할의 사건에는 모델과 토큰이 비고 PROVIDER SWITCHED 사건이 없으며 RUN FAILED 의 detail 은 남는다")
    void memberEventsHaveNoModelOrTokensAndNoProviderSwitchedButKeepRunFailedDetail() {
        AgentExecution execution = executionWithSwitchAndFailure();

        ExecutionTree tree = trees.of(ownerAs(UserRole.MEMBER), execution.id());

        assertThat(tree.root().events())
            .extracting(ExecutionEventView::eventType, ExecutionEventView::detail)
            .containsExactly(tuple("SUBAGENT_COMPLETED", "숙소를 찾는다"), tuple("RUN_FAILED", "PROVIDER_BLOCKED"));
        assertThat(tree.root().events().get(0)).satisfies(event -> {
            assertThat(event.model()).as("model").isNull();
            assertThat(event.inputTokens()).as("inputTokens").isNull();
            assertThat(event.outputTokens()).as("outputTokens").isNull();
            assertThat(event.subagentName()).isEqualTo("researcher");
            assertThat(event.durationMs()).isEqualTo(900L);
        });
        // 응답에서만 빼고 저장한 사건은 그대로 둔다.
        assertThat(events.findByExecutionIdInOrderByExecutionIdAscSequenceAsc(List.of(execution.id())))
            .extracting(ExecutionEvent::eventType)
            .containsExactly(
                ExecutionEventType.PROVIDER_SWITCHED,
                ExecutionEventType.SUBAGENT_COMPLETED,
                ExecutionEventType.RUN_FAILED);
    }


    @Test
    @DisplayName("ADMIN 역할의 사건에는 모델과 토큰이 실리고 PROVIDER SWITCHED 사건도 나온다")
    void adminEventsKeepModelTokensAndProviderSwitched() {
        AgentExecution execution = executionWithSwitchAndFailure();

        ExecutionTree tree = trees.of(ownerAs(UserRole.ADMIN), execution.id());

        assertThat(tree.root().events())
            .extracting(ExecutionEventView::eventType, ExecutionEventView::detail)
            .containsExactly(
                tuple("PROVIDER_SWITCHED", "example-provider/example-model-small"),
                tuple("SUBAGENT_COMPLETED", "숙소를 찾는다"),
                tuple("RUN_FAILED", "PROVIDER_BLOCKED"));
        assertThat(tree.root().events().get(1)).satisfies(event -> {
            assertThat(event.model()).isEqualTo("example-model-small");
            assertThat(event.inputTokens()).isEqualTo(70L);
            assertThat(event.outputTokens()).isEqualTo(9L);
        });
    }


    private static final Instant STARTED_AT = Instant.parse("2026-09-10T01:00:00Z");


    /** 내부 값이 모두 채워진 실패 실행이다. */
    private AgentExecution detailedExecution() {
        AgentExecution execution = AgentExecution.builder()
            .userId(OWNER_ID)
            .conversationId(7L)
            .agentId(agent.id())
            .profileName("tree-dad")
            .provider("example-provider")
            .model("example-model-large")
            .reasoningEffort("high")
            .reasoningEffortSource(ReasoningEffortSource.REQUESTED)
            .modelTier("DEEP")
            .requestReceivedAt(STARTED_AT.minusMillis(50))
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.FAILED)
            .errorCode("PROVIDER_BLOCKED")
            .tokens(100L, 40L, 20L, 120L)
            .cost(new ExecutionCost(5_000L, null, "USD", "2026-09"))
            .timing(STARTED_AT, STARTED_AT.plusMillis(1_234))
            .build();
        execution.markSubmitted(STARTED_AT.plusMillis(10));
        execution.markFirstDelta(STARTED_AT.plusMillis(300));
        return executions.save(execution);
    }


    /** 다른 모델로 넘어간 사건, 모델과 토큰을 가진 하위 에이전트 완료 사건, 실패 사건을 가진 실행이다. */
    private AgentExecution executionWithSwitchAndFailure() {
        AgentExecution execution = execution(OWNER_ID, null, null);
        event(execution, 1, ExecutionEventType.PROVIDER_SWITCHED, null, "example-provider/example-model-small");
        events.save(ExecutionEvent.builder()
            .executionId(execution.id())
            .sequence(2)
            .eventType(ExecutionEventType.SUBAGENT_COMPLETED)
            .subagentName("researcher")
            .durationMs(900L)
            .detail("숙소를 찾는다")
            .model("example-model-small")
            .inputTokens(70L)
            .outputTokens(9L)
            .occurredAt(Instant.now())
            .build());
        event(execution, 3, ExecutionEventType.RUN_FAILED, null, "PROVIDER_BLOCKED");
        return execution;
    }


    /** 공개하지 않는 도구, 공개하는 도구, 하위 에이전트 사건을 하나씩 가진 실행이다. */
    private AgentExecution executionWithToolAndSubagent() {
        AgentExecution execution = execution(OWNER_ID, null, null);
        event(execution, 1, ExecutionEventType.TOOL_STARTED, "terminal", "python3 run.py");
        event(execution, 2, ExecutionEventType.TOOL_STARTED, "web_search", "제주 날씨");
        event(execution, 3, ExecutionEventType.SUBAGENT_STARTED, null, "숙소를 찾는다");
        return execution;
    }


    @Test
    @DisplayName("관리자 트리는 모델 호출을 부른 실행의 노드에 끝난 시각 순으로 싣고 하위 에이전트의 이름을 붙인다")
    void adminSeesModelCallsOnTheNodeThatMadeThem() {
        AgentExecution root = execution(OWNER_ID, null, null);
        AgentExecution child = execution(OWNER_ID, root.id(), root.id());
        events.save(ExecutionEvent.builder()
            .executionId(root.id())
            .sequence(1)
            .eventType(ExecutionEventType.SUBAGENT_STARTED)
            .subagentName("조사 도우미")
            .hermesSessionId("helper-named")
            .occurredAt(STARTED_AT)
            .build());
        modelCall(root, "fos-root", 2, 9);
        modelCall(root, "fos-root", 1, 2);
        modelCall(root, "helper-named", 1, 5);
        modelCall(root, "helper-unnamed", 1, 6);
        modelCall(child, "fos-child", 1, 4);

        ExecutionNode node = trees.of(owner(), root.id()).root();

        assertThat(node.modelCalls())
            .extracting(ModelCallView::sessionId, ModelCallView::child, ModelCallView::subagentName, ModelCallView::endedAt)
            .containsExactly(
                tuple("fos-root", false, null, STARTED_AT.plusSeconds(2)),
                tuple("helper-named", true, "조사 도우미", STARTED_AT.plusSeconds(5)),
                tuple("helper-unnamed", true, null, STARTED_AT.plusSeconds(6)),
                tuple("fos-root", false, null, STARTED_AT.plusSeconds(9)));
        assertThat(node.modelCalls().getFirst())
            .extracting(ModelCallView::durationMs, ModelCallView::inputTokens, ModelCallView::cacheReadTokens, ModelCallView::outputTokens)
            .containsExactly(1_500L, 100L, null, 10L);
        assertThat(node.modelCallsMissing()).isFalse();
        assertThat(node.events()).extracting(ExecutionEventView::eventType).containsExactly("SUBAGENT_STARTED");
        assertThat(node.children()).singleElement()
            .satisfies(delegated -> assertThat(delegated.modelCalls()).extracting(ModelCallView::sessionId).containsExactly("fos-child"));
    }


    @Test
    @DisplayName("MEMBER 역할의 트리에는 모델 호출과 빠진 기록 표시가 자식 노드까지 비어 있다")
    void memberTreeHasNoModelCalls() {
        AgentExecution root = execution(OWNER_ID, null, null);
        AgentExecution child = execution(OWNER_ID, root.id(), root.id());
        modelCall(root, "fos-root", 2, 1);
        modelCall(child, "fos-child", 1, 2);

        ExecutionNode node = trees.of(ownerAs(UserRole.MEMBER), root.id()).root();

        assertThat(List.of(node, node.children().getFirst())).allSatisfy(each -> {
            assertThat(each.modelCalls()).isNull();
            assertThat(each.modelCallsMissing()).isNull();
            assertThat(each.events()).isEmpty();
        });
    }


    @Test
    @DisplayName("순번이 비었거나 종료 표식의 수보다 적게 받으면 빠진 기록이 있다고 알리고, 종료 표식이 없는 것만으로는 알리지 않는다")
    void tellsMissingModelCalls() {
        AgentExecution gap = execution(OWNER_ID, null, null);
        modelCall(gap, "fos-root", 1, 1);
        modelCall(gap, "fos-root", 2, 2);
        modelCall(gap, "fos-root", 4, 4);
        AgentExecution cutTail = execution(OWNER_ID, null, null);
        modelCall(cutTail, "fos-root", 1, 1);
        turnEnd(cutTail, "fos-root", 2);
        AgentExecution whole = execution(OWNER_ID, null, null);
        modelCall(whole, "fos-root", 1, 1);
        AgentExecution none = execution(OWNER_ID, null, null);

        assertThat(trees.of(owner(), gap.id()).root().modelCallsMissing()).isTrue();
        assertThat(trees.of(owner(), cutTail.id()).root().modelCallsMissing()).isTrue();
        assertThat(trees.of(owner(), whole.id()).root().modelCallsMissing()).isFalse();
        ExecutionNode empty = trees.of(owner(), none.id()).root();
        assertThat(empty.modelCalls()).isEmpty();
        assertThat(empty.modelCallsMissing()).isFalse();
    }


    /** 1.5초 걸린 모델 호출이 {@code STARTED_AT} 뒤 {@code endedSecond} 초에 끝났다. */
    private void modelCall(AgentExecution execution, String session, int callSequence, int endedSecond) {
        traces.receive(execution.id(), new ModelTraceFacts(session, "turn", "request-" + callSequence, false, callSequence, null, 1_500L,
            100L, 10L, null, ModelCallExtras.UNKNOWN, STARTED_AT.plusSeconds(endedSecond)), session.startsWith("helper"));
    }


    private void turnEnd(AgentExecution execution, String session, int expected) {
        traces.receive(execution.id(), new ModelTraceFacts(session, "turn", null, true, null, expected, null,
            null, null, null, ModelCallExtras.UNKNOWN, STARTED_AT), false);
    }


    private static List<Long> flatten(ExecutionNode node) {
        List<Long> ids = new ArrayList<>();
        ids.add(node.executionId());
        node.children().forEach(child -> ids.addAll(flatten(child)));
        return ids;
    }


    private static CurrentUser owner() {
        return ownerAs(UserRole.ADMIN);
    }


    private static CurrentUser ownerAs(UserRole role) {
        return new CurrentUser(OWNER_ID, "dad@example.com", "dad", 1L, role);
    }


    private AgentExecution execution(Long userId, Long parentId, Long rootId) {
        return executions.save(AgentExecution.builder()
            .userId(userId)
            .conversationId(7L)
            .agentId(agent.id())
            .parentExecutionId(parentId)
            .rootExecutionId(rootId)
            .profileName("tree-dad")
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .startedAt(Instant.now())
            .build());
    }


    private void event(AgentExecution execution, int sequence, ExecutionEventType type, String toolName) {
        event(execution, sequence, type, toolName, null);
    }


    private void event(
        AgentExecution execution, int sequence, ExecutionEventType type, String toolName, String detail) {
        events.save(ExecutionEvent.builder()
            .executionId(execution.id())
            .sequence(sequence)
            .eventType(type)
            .toolName(toolName)
            .detail(detail)
            .occurredAt(Instant.now())
            .build());
    }


    private void delegatedChild(AgentExecution root, Agent agent, String key, Instant startedAt) {
        executions.save(AgentExecution.builder()
            .userId(OWNER_ID)
            .conversationId(7L)
            .agentId(agent.id())
            .parentExecutionId(root.id())
            .rootExecutionId(root.id())
            .profileName(agent.hermesProfile())
            .costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.SUCCEEDED)
            .delegationKey("tree-" + key + "-" + root.id())
            .startedAt(startedAt)
            .build());
    }


    private void timedEvent(AgentExecution execution, int sequence, ExecutionEventType type, String toolName, Instant at) {
        events.save(ExecutionEvent.builder()
            .executionId(execution.id())
            .sequence(sequence)
            .eventType(type)
            .toolName(toolName)
            .occurredAt(at)
            .build());
    }


    /**
     * 부모를 나중에 가리키게 만든다.
     *
     * <p>엔티티에 부모를 바꾸는 길이 없다. 서로를 부모로 가리키는 어긋난 자료는 정상 경로로 만들 수
     * 없으므로 여기서만 데이터베이스를 직접 고친다.
     */
    private void pointParentTo(AgentExecution execution, AgentExecution parent) {
        jdbc.update("update agent_execution set parent_execution_id = ? where id = ?", parent.id(), execution.id());
    }
}
