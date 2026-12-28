package com.bifos.assistant.mcp.presentation;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.DynamicTest.dynamicTest;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.dto.AgentCapabilities;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.attachment.application.dto.SentTextHandover;
import com.bifos.assistant.mcp.application.McpToolCatalog;
import com.bifos.assistant.mcp.browser.application.dto.BrowserHolder;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentDelegateStepsArguments;
import com.bifos.assistant.mcp.tool.delegate.application.dto.StepsRequest;
import com.bifos.assistant.mcp.tool.delegate.application.dto.WaitingCard;
import com.bifos.assistant.mcp.tool.delegate.application.dto.WaitingCard.Kind;
import com.bifos.assistant.orchestration.delegation.application.dto.DelegationResult;
import com.bifos.assistant.orchestration.delegation.application.dto.DelegationStop;
import com.bifos.assistant.orchestration.subtask.application.dto.AskState;
import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskStopResult;
import com.bifos.assistant.orchestration.subtask.application.dto.SubtaskWaitState;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkLine;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.work.application.dto.DelegationWait;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated.Refusal;
import com.bifos.assistant.orchestration.work.application.dto.WorkOrigin;
import com.bifos.assistant.orchestration.work.application.dto.WorkWait;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import java.io.IOException;
import java.io.InputStream;
import java.time.Duration;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.DynamicTest;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestFactory;
import org.springframework.core.io.ClassPathResource;
import org.springframework.dao.QueryTimeoutException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * 맡기기 도구 여섯 개가 모델에게 보이는 모습이다. 이름, 설명, 스키마와, 부른 결과의 칸 이름과 글을 {@code resources/mcp/delegate} 의 파일과 글자까지 견준다.
 *
 * <p>글이나 칸을 일부러 바꾸면 그 파일의 같은 자리를 함께 고친다. 파일은 등록부로 옮기기 전의 코드가 준 값에서 시작했다.
 */
class DelegateToolContractTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final List<String> TOOLS = List.of("agent_list", "agent_delegate", "agent_delegate_steps", "agent_status", "agent_stop", "agent_ask_answer");
    private static final String STEP = "{\"key\":\"a\",\"name\":\"찾기\",\"agent_code\":\"worker\",\"task\":\" 찾는다 \"}";
    private static final String PLAN_STEP = "{\"key\":\"a\",\"name\":\"찾기\",\"summary\":\"찾기만\",\"task\":\"찾는다\"}";
    private static final String DELEGATE = "{\"agent_code\":\"worker\",\"task\":\"조회\"}";
    private static final String ANSWER = "{\"work_id\":1,\"ask_id\":2,\"answers\":[[\"예\"]]}";


    @Test
    @DisplayName("계획 카드를 켜고 결과를 기다릴 때 여섯 도구의 이름과 설명, 스키마가 옮기기 전과 같다")
    void keepsDefinitionsWithPlanAndWait() {
        assertThat(definitions(DelegateToolCalls.catalog(true, Duration.ofSeconds(120)))).isEqualTo(golden("definitions-plan-wait"));
    }


    @Test
    @DisplayName("계획 카드를 끄고 결과를 기다리지 않을 때도 여섯 도구의 이름과 설명, 스키마가 옮기기 전과 같다")
    void keepsDefinitionsWithoutPlanAndWait() {
        assertThat(definitions(DelegateToolCalls.catalog(false, Duration.ZERO))).isEqualTo(golden("definitions-plain"));
    }


    @Test
    @DisplayName("여섯 도구는 목록에서 옮기기 전과 같은 자리에 있다")
    void keepsPlacesInList() {
        List<String> names = DelegateToolCalls.catalog(true, Duration.ZERO).tools().stream().map(tool -> (String)tool.get("name")).toList();

        assertThat(names).containsSequence("artifact_write", "agent_list", "agent_delegate", "agent_delegate_steps", "agent_status", "agent_stop",
            "purchase_candidates");
        assertThat(names).containsSequence("ask_user", "agent_ask_answer");
        assertThat(names).doesNotHaveDuplicates();
    }


    @TestFactory
    @DisplayName("부른 결과의 칸 이름과 글, 서비스에 넘긴 값이 옮기기 전과 같다")
    Stream<DynamicTest> keepsResults() {
        JsonNode expected = golden("results");
        Map<String, Case> cases = cases();
        assertThat(expected.propertyNames()).containsExactlyInAnyOrderElementsOf(cases.keySet());
        return cases.entrySet().stream().map(entry -> dynamicTest(entry.getKey(), () -> {
            Case given = entry.getValue();
            var calls = new DelegateToolCalls();
            given.setUp().accept(calls);
            assertThat(calls.call(given.tool(), given.arguments())).isEqualTo(expected.get(entry.getKey()));
        }));
    }


    @Test
    @DisplayName("위임 도구는 두 번째 단계에서 지어낸 칸의 위치를 알려 주고 이름과 값의 자유 글은 숨긴다")
    void explainsRejectedStepWithoutEchoingPrivateData() {
        var calls = new DelegateToolCalls();
        String known = steps(STEP + "," + with(STEP, "\"known\":\"private-value\""));
        String unreadable = steps(STEP + "," + with(STEP, "\"private name\":\"private-value\""));

        JsonNode knownResult = JSON.readTree(calls.call("agent_delegate_steps", known).path("text").asString());
        JsonNode hiddenResult = JSON.readTree(calls.call("agent_delegate_steps", unreadable).path("text").asString());

        assertThat(knownResult.path("code").asString()).isEqualTo("invalid_params");
        assertThat(knownResult.path("reason").asString()).isEqualTo("invalid_arguments");
        assertThat(knownResult.path("message").asString()).endsWith("\nsteps[1] 에 없는 칸입니다. known");
        assertThat(hiddenResult.path("message").asString()).endsWith("\nsteps[1] 에 없는 칸입니다. 이름을 알 수 없는 칸");
        assertThat(knownResult.toString() + hiddenResult).doesNotContain("private-value", "private name");
    }


    @Test
    @DisplayName("의존 단계에 잘못된 항목을 주면 단계 키와 하위 작업 번호를 안내하고, 안내대로 고친 두 형태를 함께 받는다")
    void guidesRetryWithStepKeyAndSubtaskNumber() {
        String second = STEP.replace("\"key\":\"a\"", "\"key\":\"b\"");
        String invalid = steps(STEP + "," + with(second, "\"after\":[true]"));
        JsonNode rejected = JSON.readTree(new DelegateToolCalls().call("agent_delegate_steps", invalid).path("text").asString());
        assertThat(rejected.path("message").asString())
            .endsWith("\nsteps[1].after[0] 칸은 같은 요청의 단계 키(문자열) 또는 하위 작업 번호(정수)여야 합니다.");

        JsonNode corrected = JSON.readTree(steps(STEP + "," + with(second, "\"after\":[\"a\",11]")));
        var parsed = StepsRequest.of(new AgentDelegateStepsArguments(corrected)).steps().get(1);
        assertThat(parsed.afterKeys()).containsExactly("a");
        assertThat(parsed.afterSubtasks()).containsExactly(11L);
    }


    @Test
    @DisplayName("도구가 도중에 실패하면 읽기와 멈추기만 한 번 다시 부르게 하고, 맡기기와 답 넘기기는 다시 부르지 않게 한다")
    void retriesOnlyRepeatableTools() {
        assertThat(failing("agent_list", "{}")).contains("\"remaining_attempts\":1").doesNotContain("private-data");
        assertThat(failing("agent_status", "{}")).contains("\"remaining_attempts\":1").doesNotContain("private-data");
        assertThat(failing("agent_stop", "{\"subtask_id\":1}")).contains("\"remaining_attempts\":1").doesNotContain("private-data");
        assertThat(failing("agent_delegate", DELEGATE)).contains("\"remaining_attempts\":0").doesNotContain("private-data");
        assertThat(failing("agent_delegate_steps", steps(STEP))).contains("\"remaining_attempts\":0").doesNotContain("private-data");
        assertThat(failing("agent_ask_answer", ANSWER)).contains("\"remaining_attempts\":0").doesNotContain("private-data");
    }


    private static String failing(String tool, String arguments) {
        var calls = new DelegateToolCalls();
        var failure = new QueryTimeoutException("private-data");
        when(calls.delegations.list(any())).thenThrow(failure);
        when(calls.works.kindOf(any())).thenThrow(failure);
        return calls.call(tool, arguments).get("text").stringValue();
    }


    /** 도구 하나를 부르는 경우다. */
    private record Case(String tool, String arguments, Consumer<DelegateToolCalls> setUp) {
    }


    private static Map<String, Case> cases() {
        Map<String, Case> all = new LinkedHashMap<>();
        listCases(all);
        delegateCases(all);
        plainDelegateCases(all);
        stepsCases(all);
        planCases(all);
        statusCases(all);
        stopCases(all);
        answerCases(all);
        rejectedCases(all);
        return all;
    }


    private static void listCases(Map<String, Case> all) {
        all.put("list", new Case("agent_list", "{}", calls -> {
            Agent shop = agent(1L, "shop", "쇼핑 담당", "쇼핑을 맡아요");
            Agent plain = agent(2L, "plain", "비서", null);
            Agent gone = agent(3L, "gone", "기차 담당", null);
            when(calls.delegations.list(calls.user)).thenReturn(List.of(shop, plain, gone));
            when(calls.capabilities.read(List.of(shop, plain, gone))).thenReturn(Map.of(
                1L, new AgentCapabilities(List.of("쇼핑"), List.of("장보기"), false, List.of("메모"),
                    List.of(new AgentCapabilities.Preparing("일정", 3), new AgentCapabilities.Preparing("지도", null))),
                3L, new AgentCapabilities(List.of(), List.of(), true, List.of())));
        }));
        all.put("list: 없음", new Case("agent_list", "{}", calls -> {
        }));
    }


    private static void delegateCases(Map<String, Case> all) {
        all.put("delegate: 끝남", new Case("agent_delegate", DELEGATE, calls -> {
            single(calls, line(SubtaskStatus.SUCCEEDED, 5L, "답", null, false), true, true, false, true);
            when(calls.views.remainingPaymentNote(1L)).thenReturn(Optional.of("남은 결제 안내"));
        }));
        all.put("delegate: 끝났지만 결과는 따로 온다", new Case("agent_delegate", DELEGATE,
            calls -> single(calls, line(SubtaskStatus.SUCCEEDED, 5L, null, null, false), true, true, false, false)));
        all.put("delegate: 실패", new Case("agent_delegate", DELEGATE,
            calls -> single(calls, line(SubtaskStatus.FAILED, 5L, "까닭", null, false), true, true, false, true)));
        all.put("delegate: 실패했지만 결과는 따로 온다", new Case("agent_delegate", DELEGATE,
            calls -> single(calls, line(SubtaskStatus.FAILED, 5L, null, null, false), true, true, false, false)));
        all.put("delegate: 사용자가 결제를 닫음", new Case("agent_delegate", DELEGATE,
            calls -> single(calls, line(SubtaskStatus.FAILED, 5L, "까닭", null, true), true, true, false, true)));
        all.put("delegate: 그만둠", new Case("agent_delegate", DELEGATE,
            calls -> single(calls, line(SubtaskStatus.STOPPED, null, null, null, false), true, true, false, false)));
        all.put("delegate: 질문을 올림", new Case("agent_delegate", DELEGATE,
            calls -> single(calls, line(SubtaskStatus.PAUSED, 5L, null, "<질문>", false), true, false, true, false)));
        all.put("delegate: 사람을 기다림", new Case("agent_delegate", DELEGATE, calls -> {
            single(calls, line(SubtaskStatus.PAUSED, 5L, null, null, false), true, false, true, false);
            when(calls.waits.waitingOn(11L)).thenReturn(List.of("로그인", "승인"));
        }));
        all.put("delegate: 질문과 로그인을 함께 기다림", new Case("agent_delegate", DELEGATE, calls -> {
            single(calls, line(SubtaskStatus.RUNNING, 5L, null, "<질문>", false), true, false, true, false);
            when(calls.waits.waitingOn(11L)).thenReturn(List.of("로그인"));
        }));
        all.put("delegate: 브라우저 차례", new Case("agent_delegate", DELEGATE,
            calls -> single(calls, line(SubtaskStatus.BROWSER_WAIT, 5L, null, null, false), true, false, true, false)));
        all.put("delegate: 도는 중", new Case("agent_delegate", DELEGATE,
            calls -> single(calls, line(SubtaskStatus.RUNNING, 5L, null, null, false), true, false, false, false)));
        all.put("delegate: 기다리지 않음", new Case("agent_delegate",
            "{\"agent_code\":\" worker \",\"task\":\" 조회 \",\"wait\":false,\"with_user_message\":null,\"title\":\"  긴 이름 \"}", calls -> {
                when(calls.works.createSingle(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(WorkCreated.saved(1L, List.of(11L)));
                when(calls.views.work(7L, 9L, 1L, 0)).thenReturn(Optional.of(List.of(line(SubtaskStatus.RUNNING, 5L, null, null, false))));
            }));
        all.put("delegate: 원문을 넘김", new Case("agent_delegate", "{\"agent_code\":\"worker\",\"task\":\"조회\",\"with_user_message\":true,\"wait\":null,\"title\":null}", calls -> {
            single(calls, line(SubtaskStatus.WAITING, null, null, null, false), true, false, false, false);
            handsOver(calls, SentTextHandover.passed("원문 "));
        }));
        all.put("delegate: 원문을 넘기지 못함", new Case("agent_delegate", "{\"agent_code\":\"worker\",\"task\":\"조회\",\"with_user_message\":true}",
            calls -> handsOver(calls, SentTextHandover.rejected("NOT_ALLOWED", "넘길 수 없다.", "직접 한다"))));
        for (Refusal refusal : Refusal.values()) {
            all.put("delegate: 거절 " + refusal, new Case("agent_delegate", DELEGATE,
                calls -> when(calls.works.createSingle(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(WorkCreated.refused(refusal, "거절한 까닭"))));
        }
    }


    /** 일을 만들지 않는 실행의 맡기기다. */
    private static void plainDelegateCases(Map<String, Case> all) {
        all.put("plain: 바로 돌아옴", new Case("agent_delegate", "{\"agent_code\":\"worker\",\"task\":\"조회\",\"wait\":false,\"title\":\"이름\",\"model_tier\":\"INSTANT\"}", calls -> plain(calls, null)));
        all.put("plain: 기다렸지만 도는 중", new Case("agent_delegate", DELEGATE,
            calls -> plain(calls, new DelegationWait(execution(ExecutionStatus.RUNNING), false, true, false))));
        all.put("plain: 질문 대기", new Case("agent_delegate", DELEGATE,
            calls -> plain(calls, new DelegationWait(execution(ExecutionStatus.RUNNING), false, true, true))));
        all.put("plain: 예약 실행의 질문 대기", new Case("agent_delegate", DELEGATE, calls -> {
            plain(calls, new DelegationWait(execution(ExecutionStatus.RUNNING), false, true, true));
            when(calls.origin.unattended()).thenReturn(true);
        }));
        all.put("plain: 끝난 결과", new Case("agent_delegate", DELEGATE, calls -> {
            AgentExecution done = execution(ExecutionStatus.SUCCEEDED);
            plain(calls, new DelegationWait(done, true, true, false));
            when(calls.outputs.open(done)).thenReturn("답");
        }));
        all.put("plain: 원문을 넘기지 못함", new Case("agent_delegate", "{\"agent_code\":\"worker\",\"task\":\"조회\",\"with_user_message\":true}", calls -> {
            when(calls.works.kindOf(calls.origin)).thenReturn(WorkOrigin.INSIDE_SUBTASK);
            handsOver(calls, SentTextHandover.rejected("NOT_SAVED", "저장하지 못했다.", "다시 한다"));
        }));
        for (DelegationResult.Failure failure : DelegationResult.Failure.values()) {
            all.put("plain: 거절 " + failure, new Case("agent_delegate", DELEGATE, calls -> {
                when(calls.works.kindOf(calls.origin)).thenReturn(WorkOrigin.PLAIN);
                when(calls.delegations.delegate(any(), any(), any(), any(), any(), any())).thenReturn(failure == DelegationResult.Failure.MODEL_TIER_UNAVAILABLE
                    ? DelegationResult.tierRejected("고를 수 있는 단계") : DelegationResult.rejected(failure));
            }));
        }
    }


    private static void stepsCases(Map<String, Case> all) {
        String full = "{\"steps\":[" + STEP + ",{\"key\":\"b\",\"name\":\"사기\",\"agent_code\":\"shop\",\"task\":\"산다\",\"after\":[\"a\",12],\"replaces\":13,"
            + "\"model_tier\":\"PRO\",\"purchase_scope\":\"BUY\",\"purchase_sites\":[\" example.com \",\"\",3,\"b\",\"c\",\"d\",\"e\",\"f\"]}],\"work_id\":1,\"title\":\" 장보기\\n둘째 줄\",\"with_user_message\":true,\"preview\":false}";
        all.put("steps: 끝남", new Case("agent_delegate_steps", full, calls -> {
            steps(calls, new WorkWait(List.of(line(SubtaskStatus.SUCCEEDED, 5L, "답", null, false),
                new WorkLine(12L, 1L, "사기", null, SubtaskStatus.FAILED, List.of(11L), 6L, "까닭", null, true, true, false)), true, true, false, true));
            handsOver(calls, SentTextHandover.passed("원문 "));
            calls.tellsReach();
        }));
        all.put("steps: 결제를 닫은 실패와 다른 실패", new Case("agent_delegate_steps", steps(STEP), calls -> steps(calls, new WorkWait(
            List.of(line(SubtaskStatus.FAILED, 5L, "까닭", null, true), line(SubtaskStatus.FAILED, 6L, "까닭", null, false)), true, true, false, true))));
        all.put("steps: 기다리지 않음", new Case("agent_delegate_steps", steps(STEP), calls -> steps(calls, new WorkWait(List.of(
            line(SubtaskStatus.PAUSED, 5L, null, "<질문>", false), line(SubtaskStatus.BROWSER_WAIT, null, null, null, false)), false, false, true, false))));
        all.put("steps: 원문을 넘기지 못함", new Case("agent_delegate_steps", "{\"steps\":[" + STEP + "],\"with_user_message\":true}",
            calls -> handsOver(calls, SentTextHandover.rejected("INVALID_INPUT", "원문이 없다.", "task 에 적는다"))));
        for (Refusal refusal : Refusal.values()) {
            all.put("steps: 거절 " + refusal, new Case("agent_delegate_steps", steps(STEP),
                calls -> when(calls.works.create(any(), any(), any(), any(), any(), any(), any())).thenReturn(WorkCreated.refused(refusal, "거절한 까닭"))));
        }
    }


    private static void planCases(Map<String, Case> all) {
        String full = "{\"preview\":true,\"plan_only\":null,\"steps\":[" + PLAN_STEP + ",{\"key\":\"b\",\"name\":\"사기\",\"summary\":\"산다\",\"agent_code\":null,\"task\":\"산다\",\"after\":[\"a\"],"
            + "\"purchase_scope\":\"BUY\",\"purchase_sites\":[\"example.com\"]}],\"work_id\":3,\"title\":\" 장보기 \",\"with_user_message\":true,"
            + "\"questions\":[{\"key\":\"q\",\"label\":\"예산\",\"chips\":[\"만원\",\"이만원\"]}],\"known\":[\"우유\"]}";
        all.put("plan: 시작함", new Case("agent_delegate_steps", full, calls -> {
            planned(calls);
            when(calls.starts.automatic(any(), any(), any(), any())).thenReturn(true);
            calls.tellsReach();
        }));
        all.put("plan: 답을 기다림", new Case("agent_delegate_steps", "{\"preview\":true,\"steps\":[" + PLAN_STEP + "]}", DelegateToolContractTest::planned));
        all.put("plan: 계획만", new Case("agent_delegate_steps", "{\"preview\":true,\"plan_only\":true,\"steps\":[" + PLAN_STEP + "],\"questions\":null,\"known\":null}",
            DelegateToolContractTest::planned));
        for (Refusal refusal : Refusal.values()) {
            all.put("plan: 거절 " + refusal, new Case("agent_delegate_steps", "{\"preview\":true,\"steps\":[" + PLAN_STEP + "]}",
                calls -> when(calls.drafts.save(any(), any(), any(), any())).thenReturn(WorkCreated.refused(refusal, "거절한 까닭"))));
        }
        String known = "\"known\":[\"우유\"]";
        String replaced = with(STEP, "\"summary\":\"찾기만\",\"replaces\":13");
        all.put("plan: preview 없이 조건과 단계 설명", new Case("agent_delegate_steps", "{\"preview\":false,\"steps\":[" + PLAN_STEP + "]," + known + "}", DelegateToolContractTest::planned));
        all.put("plan: preview 없이 단계 설명만", new Case("agent_delegate_steps", steps(PLAN_STEP), DelegateToolContractTest::planned));
        all.put("plan: 단계 설명을 지시로 채움", new Case("agent_delegate_steps", "{\"steps\":[" + STEP + "]," + known + "}", DelegateToolContractTest::planned));
        all.put("plan: preview 없이 work_id", new Case("agent_delegate_steps", "{\"work_id\":1,\"steps\":[" + PLAN_STEP + "]," + known + "}", DelegateToolContractTest::planned));
        all.put("plan: 조건과 다시 할 단계", new Case("agent_delegate_steps", "{\"steps\":[" + replaced + "]," + known + "}", DelegateToolContractTest::planned));
        all.put("plan: preview 와 번호로 적은 after", new Case("agent_delegate_steps", plan(with(PLAN_STEP, "\"after\":[1]")), DelegateToolContractTest::planned));
        all.put("steps: 단계 설명이 붙은 다시 할 단계", new Case("agent_delegate_steps", steps(replaced),
            calls -> steps(calls, new WorkWait(List.of(line(SubtaskStatus.RUNNING, 5L, null, null, false)), true, false, false, false))));
        all.put("steps: 빈 계획 칸", new Case("agent_delegate_steps", "{\"plan_only\":false,\"questions\":[],\"known\":[],\"steps\":[" + STEP + "]}",
            calls -> steps(calls, new WorkWait(List.of(line(SubtaskStatus.RUNNING, 5L, null, null, false)), true, false, false, false))));
        all.put("plan: 설정이 꺼졌는데 preview 없이 조건", new Case("agent_delegate_steps", "{\"steps\":[" + STEP + "]," + known + "}", calls -> calls.planPreview = false));
        all.put("plan: 설정이 꺼짐", new Case("agent_delegate_steps", "{\"preview\":true,\"steps\":[" + PLAN_STEP + "]}", calls -> calls.planPreview = false));
    }


    private static void statusCases(Map<String, Case> all) {
        for (ExecutionStatus status : ExecutionStatus.values()) {
            all.put("status: 실행 " + status, new Case("agent_status", "{\"execution_id\":5,\"wait_seconds\":3}", calls -> {
                AgentExecution execution = found(calls, status);
                when(calls.outputs.open(execution)).thenReturn("쓴 답");
            }));
        }
        all.put("status: 글 없이 실패", new Case("agent_status", "{\"execution_id\":5,\"work_id\":null,\"wait_seconds\":null}", calls -> found(calls, ExecutionStatus.FAILED)));
        all.put("status: 코드 있는 실패", new Case("agent_status", "{\"execution_id\":5}", calls -> {
            AgentExecution execution = found(calls, ExecutionStatus.FAILED);
            when(execution.errorCode()).thenReturn("HERMES_BUSY");
        }));
        all.put("status: 연결 없는 에이전트의 답은 감싸지 않음", new Case("agent_status", "{\"execution_id\":5}", calls -> {
            AgentExecution execution = found(calls, ExecutionStatus.SUCCEEDED);
            Agent worker = agent(4L, "worker", "일꾼", null);
            when(execution.agentId()).thenReturn(4L);
            when(calls.agents.findById(4L)).thenReturn(Optional.of(worker));
            when(calls.outputs.open(execution)).thenReturn("쓴 답");
        }));
        all.put("status: 없는 실행", new Case("agent_status", "{\"execution_id\":5}", calls -> {
        }));
        for (AskState state : AskState.values()) {
            all.put("status: 질문 " + state, new Case("agent_status", "{\"execution_id\":5}", calls -> {
                found(calls, ExecutionStatus.SUCCEEDED);
                when(calls.asks.stateOf(5L)).thenReturn(Optional.of(state));
            }));
        }
        all.put("status: 아래 실행의 질문", new Case("agent_status", "{\"execution_id\":5}", calls -> {
            found(calls, ExecutionStatus.RUNNING);
            when(calls.asks.askingUnder(5L, 42L)).thenReturn(true);
            when(calls.membership.inWork(42L)).thenReturn(true);
        }));
        all.put("status: 예약에서 올라온 질문", new Case("agent_status", "{\"execution_id\":5}", calls -> {
            found(calls, ExecutionStatus.RUNNING);
            when(calls.asks.askingUnder(5L, 42L)).thenReturn(true);
            when(calls.asks.questionsUnder(5L, 42L)).thenReturn(List.of("예산 (묻는 까닭: 상한이 없어요)"));
            when(calls.membership.inPromotedWork(5L)).thenReturn(true);
        }));
        all.put("status: 일 목록", new Case("agent_status", "{}", calls -> {
            when(calls.views.open(7L, 9L)).thenReturn(List.of(List.of(line(SubtaskStatus.PAUSED, 5L, null, null, false)), List.of(line(SubtaskStatus.WAITING, null, null, null, false))));
            when(calls.waits.of(eq(11L), any())).thenReturn(new SubtaskWaitState(false, false, List.of(), true, false, null, null));
        }));
        all.put("status: 빈 일 목록", new Case("agent_status", "{\"work_id\":null}", calls -> {
        }));
        all.put("status: 맡긴 일 없이 카드만 남음", new Case("agent_status", "{}", calls -> when(calls.cards.open(7L, 9L)).thenReturn(List.of(
            new WaitingCard(Kind.HANDOFF, "쇼핑몰 로그인", DelegateToolCalls.NOW, true), new WaitingCard(Kind.APPROVAL, "메일 보내기", DelegateToolCalls.NOW, false)))));
        all.put("status: 브라우저를 기다리는 일", new Case("agent_status", "{}", calls -> {
            when(calls.views.open(7L, 9L)).thenReturn(List.of(List.of(line(SubtaskStatus.BROWSER_WAIT, null, null, null, false))));
            when(calls.browserTurns.holder(7L, "subtask:11"))
                .thenReturn(Optional.of(new BrowserHolder(BrowserHolder.Kind.CONVERSATION, "장보기", BrowserHolder.State.WORKING, "/chat/c1", null)));
        }));
        all.put("status: 브라우저를 기다리는 일 하나", new Case("agent_status", "{\"work_id\":1}", calls -> {
            when(calls.views.work(7L, 9L, 1L, 500)).thenReturn(Optional.of(List.of(line(SubtaskStatus.BROWSER_WAIT, null, null, null, false))));
            when(calls.browserTurns.holder(7L, "subtask:11"))
                .thenReturn(Optional.of(new BrowserHolder(BrowserHolder.Kind.CONVERSATION, "장보기", BrowserHolder.State.WORKING, "/chat/c1", null)));
        }));
        all.put("status: 일 하나", new Case("agent_status", "{\"work_id\":1}", calls -> {
            when(calls.views.work(7L, 9L, 1L, 500)).thenReturn(Optional.of(List.of(line(SubtaskStatus.PAUSED, 5L, null, null, false))));
            when(calls.waits.of(eq(11L), any())).thenReturn(new SubtaskWaitState(true, false, List.of(), true, false, null, null));
            when(calls.waits.waitingOn(11L)).thenReturn(List.of("승인"));
        }));
        all.put("status: 질문과 로그인을 함께 기다림", new Case("agent_status", "{\"work_id\":1}", calls -> {
            when(calls.views.work(7L, 9L, 1L, 500)).thenReturn(Optional.of(List.of(line(SubtaskStatus.PAUSED, 5L, null, "<질문>", false))));
            when(calls.waits.of(eq(11L), any())).thenReturn(new SubtaskWaitState(true, false, List.of(), false, false, null, null));
            when(calls.waits.waitingOn(11L)).thenReturn(List.of("로그인"));
        }));
        all.put("status: 없는 일", new Case("agent_status", "{\"work_id\":1}", calls -> when(calls.views.work(anyLong(), anyLong(), anyLong(), anyInt())).thenReturn(Optional.empty())));
        all.put("status: 일을 만들지 않는 실행", new Case("agent_status", "{\"work_id\":1}", calls -> when(calls.works.kindOf(calls.origin)).thenReturn(WorkOrigin.PLAIN)));
    }


    private static void stopCases(Map<String, Case> all) {
        all.put("stop: 실행을 멈추는 중", new Case("agent_stop", "{\"execution_id\":5}", calls -> stops(calls, ExecutionStatus.RUNNING, true)));
        all.put("stop: 보내지 못한 중지", new Case("agent_stop", "{\"execution_id\":5}", calls -> stops(calls, ExecutionStatus.RUNNING, false)));
        all.put("stop: 멈춘 실행", new Case("agent_stop", "{\"execution_id\":5}", calls -> stops(calls, ExecutionStatus.CANCELLED, true)));
        all.put("stop: 결제를 보내고 결과를 기다리는 실행", new Case("agent_stop", "{\"execution_id\":5}", calls -> stopsSubtask(calls, SubtaskStopResult.PAYMENT_SENT)));
        all.put("stop: 결제를 보내고 끝난 하위 작업의 실행", new Case("agent_stop", "{\"execution_id\":5}", calls -> {
            AgentExecution failed = execution(ExecutionStatus.FAILED);
            when(failed.subtaskId()).thenReturn(11L);
            when(calls.delegations.status(calls.user, calls.origin, 5L)).thenReturn(Optional.of(failed));
            when(calls.scheduler.keptByEnded(7L, 11L, 5L)).thenReturn(Optional.of(SubtaskStopResult.PAYMENT_SENT));
        }));
        all.put("stop: 결제를 할 일로 옮긴 하위 작업의 실행", new Case("agent_stop", "{\"execution_id\":5}", calls -> stopsSubtask(calls, SubtaskStopResult.PAYMENT_DEFERRED)));
        all.put("stop: 멈춘 하위 작업의 실행", new Case("agent_stop", "{\"execution_id\":5}", calls -> stopsSubtask(calls, SubtaskStopResult.STOPPED)));
        all.put("stop: 승인한 작업이 도는 하위 작업의 실행", new Case("agent_stop", "{\"execution_id\":5}", calls -> stopsSubtask(calls, SubtaskStopResult.APPROVED_RUNNING)));
        all.put("stop: 없는 실행", new Case("agent_stop", "{\"execution_id\":5}", calls -> {
        }));
        for (SubtaskStopResult result : SubtaskStopResult.values()) {
            all.put("stop: 하위 작업 " + result, new Case("agent_stop", "{\"subtask_id\":11}",
                calls -> when(calls.scheduler.stopInConversation(7L, 9L, 11L)).thenReturn(Optional.of(result))));
            all.put("stop: 일 " + result, new Case("agent_stop", "{\"work_id\":1}", calls -> when(calls.scheduler.stopWorkByAssistant(7L, 9L, 1L)).thenReturn(result)));
        }
        all.put("stop: 없는 하위 작업", new Case("agent_stop", "{\"subtask_id\":11}", calls -> {
        }));
        all.put("stop: 없는 일", new Case("agent_stop", "{\"work_id\":1}",
            calls -> doThrow(new ApiException(ErrorCode.TASK_NOT_FOUND, "private")).when(calls.scheduler).stopWorkByAssistant(7L, 9L, 1L)));
        for (String target : List.of("subtask_id", "work_id")) {
            all.put("stop: 일을 만들지 않는 실행의 " + target, new Case("agent_stop", "{\"" + target + "\":11}",
                calls -> when(calls.works.kindOf(calls.origin)).thenReturn(WorkOrigin.INSIDE_SUBTASK)));
        }
        all.put("stop: 계획 설정이 꺼진 work_id", new Case("agent_stop", "{\"work_id\":1}", calls -> calls.planPreview = false));
    }


    private static void answerCases(Map<String, Case> all) {
        all.put("answer", new Case("agent_ask_answer", "{\"work_id\":1,\"ask_id\":2,\"answers\":[[\" 예 \",\"\"],[]]}",
            calls -> when(calls.replies.reply(any(), any(), any(), any(), any(), any(), any())).thenReturn(true)));
        all.put("answer: 질문보다 먼저 온 글", new Case("agent_ask_answer", ANSWER, calls -> {
        }));
        all.put("answer: 사람 글이 없는 실행", new Case("agent_ask_answer", ANSWER, calls -> when(calls.origin.questionMessageId()).thenReturn(null)));
        all.put("answer: 일을 만들지 않는 실행", new Case("agent_ask_answer", ANSWER, calls -> when(calls.works.kindOf(calls.origin)).thenReturn(WorkOrigin.PLAIN)));
        for (ErrorCode code : List.of(ErrorCode.VALIDATION_FAILED, ErrorCode.ASK_ALREADY_ANSWERED, ErrorCode.ASK_CLOSED, ErrorCode.TASK_NOT_FOUND)) {
            all.put("answer: " + code, new Case("agent_ask_answer", ANSWER,
                calls -> when(calls.replies.reply(any(), any(), any(), any(), any(), any(), any())).thenThrow(new ApiException(code, "까닭"))));
        }
    }


    /** 인자 오류다. 글자가 같은지와 함께, 받던 것을 막거나 막던 것을 받지 않는지 본다. */
    private static void rejectedCases(Map<String, Case> all) {
        String longTask = "가".repeat(8001);
        Map<String, List<String>> rejected = new LinkedHashMap<>();
        rejected.put("agent_list", List.of("{\"x\":1}"));
        rejected.put("agent_delegate", List.of("{}", "{\"agent_code\":\"a\"}", "{\"agent_code\":\"a\",\"task\":\" \"}", "{\"agent_code\":\"a\",\"task\":null}",
            "{\"agent_code\":1,\"task\":\"b\"}", "{\"agent_code\":\"a\",\"task\":\"b\",\"x\":1}", "{\"agent_code\":\"a\",\"task\":\"b\",\"wait\":\"no\"}",
            "{\"agent_code\":\"a\",\"task\":\"b\",\"with_user_message\":1}", "{\"agent_code\":\"a\",\"task\":\"b\",\"title\":1}", "{\"agent_code\":\"a\",\"task\":\"" + longTask + "\"}"));
        rejected.put("agent_delegate_steps", List.of("{}", "{\"steps\":[]}", "{\"steps\":{}}", steps("1"), steps("{\"key\":\"a\"}"), steps(with(STEP, "\"x\":1")),
            steps(with(STEP, "\"summary\":1")), steps(with(STEP, "\"purchase_scope\":null")), steps(with(STEP, "\"purchase_scope\":\"ALL\"")), steps(with(STEP, "\"replaces\":\"1\"")),
            steps(with(STEP, "\"after\":\"a\"")), steps(with(STEP, "\"after\":[1.5]")), "{\"steps\":[" + STEP + "],\"questions\":{\"q\":1}}", "{\"steps\":[" + STEP + "],\"work_id\":\"1\"}",
            "{\"steps\":[" + STEP + "],\"title\":1}", "{\"steps\":[" + STEP + "],\"with_user_message\":1}", steps(String.join(",", Collections.nCopies(51, STEP))),
            "{\"preview\":null,\"steps\":[" + STEP + "]}", "{\"preview\":\"true\",\"steps\":[" + PLAN_STEP + "]}", plan(with(STEP, "\"summary\":1")), plan(with(PLAN_STEP, "\"replaces\":1")), plan(with(PLAN_STEP, "\"after\":[1]")),
            plan(with(PLAN_STEP, "\"agent_code\":1")), plan(with(PLAN_STEP, "\"purchase_scope\":null")), "{\"preview\":true,\"steps\":[]}",
            "{\"preview\":true,\"plan_only\":1,\"steps\":[" + PLAN_STEP + "]}", "{\"preview\":true,\"known\":[1],\"steps\":[" + PLAN_STEP + "]}",
            "{\"preview\":true,\"questions\":[{\"key\":\"q\"}],\"steps\":[" + PLAN_STEP + "]}", "{\"preview\":true,\"questions\":{},\"steps\":[" + PLAN_STEP + "]}",
            "{\"preview\":true,\"x\":1,\"steps\":[" + PLAN_STEP + "]}"));
        rejected.put("agent_status", List.of("{\"x\":1}", "{\"execution_id\":\"5\"}", "{\"execution_id\":5,\"work_id\":1}", "{\"wait_seconds\":1}", "{\"work_id\":1,\"wait_seconds\":1}",
            "{\"execution_id\":5,\"wait_seconds\":-1}", "{\"execution_id\":1.5}"));
        rejected.put("agent_stop", List.of("{}", "{\"execution_id\":5,\"subtask_id\":1}", "{\"execution_id\":null}", "{\"subtask_id\":\"1\"}", "{\"work_id\":null}", "{\"work_id\":\"1\"}",
            "{\"execution_id\":5,\"work_id\":null}", "{\"x\":1}"));
        rejected.put("agent_ask_answer", List.of("{}", "{\"work_id\":1,\"ask_id\":2}", "{\"work_id\":1,\"ask_id\":2,\"answers\":[]}", "{\"work_id\":1,\"ask_id\":2,\"answers\":null}",
            "{\"work_id\":1,\"ask_id\":2,\"answers\":[\"예\"]}", "{\"work_id\":1,\"ask_id\":2,\"answers\":[[1]]}", "{\"work_id\":\"1\",\"ask_id\":2,\"answers\":[[\"예\"]]}",
            "{\"work_id\":1,\"ask_id\":2,\"answers\":[[\"예\"]],\"x\":1}"));
        rejected.forEach((tool, given) -> {
            for (int i = 0; i < given.size(); i++) {
                all.put("rejected: " + tool + " " + (i + 1), new Case(tool, given.get(i), calls -> {
                }));
            }
        });
    }


    private static String steps(String step) {
        return "{\"steps\":[" + step + "]}";
    }


    private static String plan(String step) {
        return "{\"preview\":true,\"steps\":[" + step + "]}";
    }


    private static String with(String object, String field) {
        return object.substring(0, object.length() - 1) + "," + field + "}";
    }


    private static void single(DelegateToolCalls calls, WorkLine line, boolean waited, boolean ended, boolean needsPerson, boolean delivered) {
        when(calls.works.createSingle(any(), any(), any(), any(), any(), any(), any(), any())).thenReturn(WorkCreated.saved(1L, List.of(11L)));
        when(calls.waiter.awaitWork(calls.origin, 1L)).thenReturn(new WorkWait(List.of(line), waited, ended, needsPerson, delivered));
    }


    private static void steps(DelegateToolCalls calls, WorkWait waited) {
        when(calls.works.create(any(), any(), any(), any(), any(), any(), any())).thenReturn(WorkCreated.saved(1L, List.of(11L, 12L)));
        when(calls.waiter.awaitWork(calls.origin, 1L)).thenReturn(waited);
        when(calls.waits.of(any(), any())).thenReturn(SubtaskWaitState.NONE);
    }


    private static void planned(DelegateToolCalls calls) {
        when(calls.drafts.save(any(), any(), any(), any())).thenReturn(WorkCreated.saved(3L, List.of(31L, 32L)));
    }


    private static void plain(DelegateToolCalls calls, DelegationWait waited) {
        when(calls.works.kindOf(calls.origin)).thenReturn(WorkOrigin.PLAIN);
        when(calls.delegations.delegate(any(), any(), any(), any(), any(), any())).thenReturn(DelegationResult.started(5L, ExecutionStatus.RUNNING));
        when(calls.waiter.await(calls.origin, 5L)).thenReturn(waited);
    }


    private static void handsOver(DelegateToolCalls calls, SentTextHandover handover) {
        when(calls.sentTexts.handOver(any(), any(), any(), any(), any())).thenReturn(handover);
    }


    private static AgentExecution found(DelegateToolCalls calls, ExecutionStatus status) {
        AgentExecution execution = execution(status);
        when(calls.delegations.status(any(), any(), any(), any())).thenReturn(Optional.of(execution));
        return execution;
    }


    /** 하위 작업의 지금 실행을 멈추라고 했고, 답을 만들 때 실행은 아직 끝나지 않았다. */
    private static void stopsSubtask(DelegateToolCalls calls, SubtaskStopResult result) {
        AgentExecution running = execution(ExecutionStatus.RUNNING);
        when(running.subtaskId()).thenReturn(11L);
        when(calls.delegations.status(calls.user, calls.origin, 5L)).thenReturn(Optional.of(running));
        when(calls.scheduler.stopCurrentExecution(7L, 11L, 5L)).thenReturn(Optional.of(result));
    }


    private static void stops(DelegateToolCalls calls, ExecutionStatus status, boolean requested) {
        AgentExecution execution = execution(status);
        when(calls.delegations.stop(calls.user, calls.origin, 5L)).thenReturn(Optional.of(new DelegationStop(execution, requested)));
    }


    private static AgentExecution execution(ExecutionStatus status) {
        AgentExecution execution = mock(AgentExecution.class);
        when(execution.id()).thenReturn(5L);
        when(execution.status()).thenReturn(status);
        when(execution.agentId()).thenReturn(null);
        when(execution.subtaskId()).thenReturn(null);
        return execution;
    }


    private static WorkLine line(SubtaskStatus status, Long executionId, String result, String asking, boolean paymentClosed) {
        return new WorkLine(11L, 1L, "찾기", "worker", status, List.of(), executionId, result, asking, paymentClosed, paymentClosed, false);
    }


    private static Agent agent(Long id, String code, String name, String description) {
        Agent agent = mock(Agent.class);
        when(agent.id()).thenReturn(id);
        when(agent.code()).thenReturn(code);
        when(agent.name()).thenReturn(name);
        when(agent.description()).thenReturn(description);
        return agent;
    }


    private static JsonNode definitions(McpToolCatalog catalog) {
        Map<String, Object> found = new LinkedHashMap<>();
        catalog.tools().stream().filter(tool -> TOOLS.contains(tool.get("name"))).forEach(tool -> found.put((String)tool.get("name"), tool));
        return JSON.readTree(JSON.writeValueAsString(found));
    }


    private static JsonNode golden(String name) {
        try (InputStream in = new ClassPathResource("mcp/delegate/" + name + ".json").getInputStream()) {
            return JSON.readTree(in);
        } catch (IOException ex) {
            throw new IllegalStateException(ex);
        }
    }
}
