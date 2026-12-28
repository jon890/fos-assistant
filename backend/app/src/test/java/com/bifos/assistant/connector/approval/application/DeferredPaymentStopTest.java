package com.bifos.assistant.connector.approval.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doNothing;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.domain.type.CostMode;
import com.bifos.assistant.connector.action.domain.ConnectorAction;
import com.bifos.assistant.connector.payment.application.PaymentContinuations;
import com.bifos.assistant.connector.payment.domain.PaymentPhase;
import com.bifos.assistant.connector.payment.infra.PaymentFlowCodec;
import com.bifos.assistant.followup.application.FollowUpService;
import com.bifos.assistant.mcp.application.dto.McpCallContext;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.tool.delegate.application.DelegateToolBeans;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentStopArguments;
import com.bifos.assistant.orchestration.delegation.application.AgentDelegationService;
import com.bifos.assistant.orchestration.delegation.application.dto.DelegationStop;
import com.bifos.assistant.orchestration.subtask.application.SubtaskScheduler;
import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskStopResult;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkStep;
import com.bifos.assistant.orchestration.subtask.application.port.SubtaskWaits;
import com.bifos.assistant.orchestration.subtask.domain.type.PurchaseScope;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated.Refusal;
import com.bifos.assistant.usage.execution.application.ExecutionOutputs;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import java.sql.Timestamp;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;

/** 맡긴 구매가 보낸 결제를 할 일로 옮긴 뒤, 비서가 그 하위 작업을 멈추거나 고치려 할 때 받는 답을 본다. */
class DeferredPaymentStopTest extends ProductOfferTestBase {

    @Autowired
    PaymentFlowCodec codec;
    @Autowired
    PaymentContinuations continuations;
    @Autowired
    FollowUpService followUps;
    @Autowired
    SubtaskScheduler subtasks;
    @Autowired
    SubtaskWaits waits;
    @Autowired
    WorkDelegations works;
    @Autowired
    ExecutionOutputs outputs;
    @Autowired
    AgentExecutionRepository executionRows;
    private Long subtaskId;


    @AfterEach
    void forgetSubtask() {
        jdbc.update("update agent_execution set subtask_id = null, delegation_key = null where user_id = ?", user.id());
        jdbc.update("delete from delegated_subtask where user_id = ?", user.id());
    }


    @ParameterizedTest(name = "하위 작업={0}")
    @ValueSource(strings = {"RUNNING", "SUCCEEDED"})
    @DisplayName("보낸 결제를 할 일로 옮겼으면 비서가 멈추거나 바꾸려 할 때 그만두기 대신 할 일을 안내할 답을 받고, 할 일을 닫으면 그 답이 사라진다")
    void assistantPointsToPaymentTodo(String status) throws Exception {
        doNothing().when(continuations).request(any(), any());
        ConnectorAction waiting = deferredPayment(status);

        assertThat(subtasks.stopInConversation(user.id(), conversationId(), subtaskId)).contains(SubtaskStopResult.PAYMENT_DEFERRED);
        assertThat(subtasks.stopWorkByAssistant(user.id(), conversationId(), subtaskId)).isEqualTo(SubtaskStopResult.PAYMENT_DEFERRED);
        assertThat(stopByExecution()).contains("할 일로 옮겨 두어", "주문 내역", "그 할 일을 닫으라고").doesNotContain("끝냄", "그만둠", "지금 하기", "그만두기를 누르라고 안내한다", "다시 맡기거나");
        assertThat(editPurchase()).isEqualTo(Refusal.PURCHASE_NOT_REPLACEABLE);
        assertThat(phase(waiting)).as("미룬 결제도 그대로다").isEqualTo(PaymentPhase.DEFERRED);
        assertThat(subtaskStatus()).isEqualTo(status);

        var todo = followUps.list(user).stream().filter(row -> row.title().contains("결제 마치기")).findFirst().orElseThrow();
        followUps.drop(user, todo.publicId());
        assertThat(subtasks.stopInConversation(user.id(), conversationId(), subtaskId))
            .contains(status.equals("RUNNING") ? SubtaskStopResult.STOPPED : SubtaskStopResult.ALREADY_ENDED);
    }


    /** 하위 작업이 보낸 결제의 인증을 넘겼는데 열지 않은 채 시간이 지나 할 일로 내려갔다. */
    private ConnectorAction deferredPayment(String status) throws Exception {
        var ready = prepareFinalPurchase();
        waitForPaymentAuthentication();
        ConnectorAction waiting = approveAndWait(ready);
        assertThat(phase(waiting)).isEqualTo(PaymentPhase.HANDED);
        subtaskId = inSubtask(status);
        assertThat(subtasks.stopInConversation(user.id(), conversationId(), subtaskId)).as("미루기 전").contains(SubtaskStopResult.PAYMENT_SENT);
        assertThat(resumes.endStale(now.plus(Duration.ofMinutes(31)))).isPositive();
        assertThat(phase(waiting)).isEqualTo(PaymentPhase.DEFERRED);
        return waiting;
    }


    private PaymentPhase phase(ConnectorAction action) {
        Long root = actions.findByPublicId(action.publicId()).orElseThrow().paymentRootId();
        return codec.open(actions.findById(root).orElseThrow()).orElseThrow().phase();
    }


    private Refusal editPurchase() {
        var step = new WorkStep("again", "다시", profile, "다른 곳에서 산다", List.of(), List.of(), subtaskId, PurchaseScope.BUY);
        return works.create(user, conversationRun(), "edit-" + UUID.randomUUID(), List.of(step), subtaskId, null, Map.of()).refusal();
    }


    private String stopByExecution() {
        Long executionId = caller().id();
        var delegated = mock(AgentDelegationService.class);
        when(delegated.status(any(), any(), any())).thenAnswer(call -> executionRows.findById(executionId));
        when(delegated.stop(any(), any(), any())).thenAnswer(call -> executionRows.findById(executionId).map(row -> new DelegationStop(row, false)));
        var tool = DelegateToolBeans.builder().delegations(delegated).outputs(outputs).waits(waits).scheduler(subtasks).clock(clock).build().stop();
        return tool.call(new McpCaller(user, conversationRun(), new McpCallContext(session, session, "call-stop")),
            new AgentStopArguments(executionId, null, null)).toString();
    }


    private AgentExecution caller() {
        return executionRows.findById(jdbc.queryForObject("select id from agent_execution where hermes_session_id = ? order by id limit 1", Long.class, session))
            .orElseThrow();
    }


    private AgentExecution conversationRun() {
        AgentExecution caller = caller();
        return executionRows.save(AgentExecution.builder().userId(user.id()).agentId(caller.agentId()).conversationId(conversationId())
            .profileName(caller.profileName()).hermesSessionId("fos-" + UUID.randomUUID()).costMode(CostMode.SUBSCRIPTION)
            .status(ExecutionStatus.RUNNING).startedAt(clock.instant()).build());
    }


    private String subtaskStatus() {
        return jdbc.queryForObject("select status from delegated_subtask where id = ?", String.class, subtaskId);
    }


    /** 결제를 보낸 실행을 이 상태의 하위 작업에 넣는다. */
    private Long inSubtask(String status) {
        Timestamp at = Timestamp.from(clock.instant());
        AgentExecution caller = caller();
        String key = "deferred-" + UUID.randomUUID();
        jdbc.update("insert into delegated_subtask (work_id, seq, create_key, user_id, conversation_id, agent_id, name_text, task_text, depends_on, status,"
            + " queued_at, paused_at, runtime_session_id, correlation_session_id, purchase_scope, current_execution_id, created_at, updated_at)"
            + " values (0, 0, ?, ?, ?, ?, '구매', '구매 진행', '[]', ?, ?, ?, ?, ?, 'BUY', ?, ?, ?)",
            key, user.id(), conversationId(), caller.agentId(), status, at, at, session, session, caller.id(), at, at);
        Long id = jdbc.queryForObject("select id from delegated_subtask where create_key = ?", Long.class, key);
        jdbc.update("update delegated_subtask set work_id = ? where id = ?", id, id);
        jdbc.update("update agent_execution set subtask_id = ?, delegation_key = ?, status = ? where id = ?", id, "delegation-" + id, status, caller.id());
        return id;
    }
}
