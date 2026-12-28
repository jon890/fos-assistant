package com.bifos.assistant.task.directedwrite.application.service;

import com.bifos.assistant.agent.application.AgentProfileChanges;
import com.bifos.assistant.agent.domain.Agent;
import com.bifos.assistant.chat.conversation.domain.RunSession;
import com.bifos.assistant.chat.modelchoice.application.ModelTierService;
import com.bifos.assistant.chat.modelchoice.application.dto.ResolvedModelTier;
import com.bifos.assistant.connector.connection.application.dto.ScheduledWriteTool;
import com.bifos.assistant.model.domain.ModelChoice;
import com.bifos.assistant.runtime.application.dto.RunCommand;
import com.bifos.assistant.runtime.domain.RunWait;
import com.bifos.assistant.runtime.domain.type.RuntimeKind;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.util.ModelAnswerJson;
import com.bifos.assistant.task.directedwrite.application.dto.DirectedWriteQuestion;
import com.bifos.assistant.task.directedwrite.config.DirectedWriteProperties;
import com.bifos.assistant.task.domain.WriteTarget;
import com.bifos.assistant.usage.execution.application.LoginJudgeExecutions;
import com.bifos.assistant.usage.execution.application.ModelAskRuns;
import com.bifos.assistant.usage.execution.application.dto.ModelAnswer;
import com.bifos.assistant.usage.execution.application.dto.ModelQuestion;
import com.bifos.assistant.usage.execution.application.dto.UnfinishedRun;
import com.bifos.assistant.usage.execution.application.port.JudgmentSessionCleanup;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.type.ExecutionEventType;
import com.bifos.assistant.usage.execution.domain.type.ExecutionStatus;
import com.bifos.assistant.usage.execution.infra.AgentExecutionRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * 지시와 대화에서 적은 지시의 근거가 된 사용자의 글, 열린 도구의 목록만 받은 별도 Hermes 실행에 지시가 시킨 쓰기를 묻는다(docs/features/proactive/scheduled-write-permission/design.md 의 「시킨 쓰기 읽기」).
 *
 * <p>새 session 이라 앞 대화와 메일이 없다. 도구 호출은 서버가 모두 거절하고({@link RunSession#withoutTools}), 서버에 묻지 않는 도구는 fos-ctx 가 막는다. 부른 기록이 있으면 답도 버린다.
 * 판단 줄은 발화의 루트로 적지 않아 그 실행 자신은 쓰지 못한다. 지시와 모델 답은 줄과 로그에 넣지 않는다. 트랜잭션 밖에서 부른다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class DirectedWriteJudge {

    static final String INSTRUCTIONS_RESOURCE = "/task/directed-write-judge.txt";
    private static final String FAILED = "HERMES_ERROR";
    /** 한 발화에서 묻는 횟수다. 예약 turn 이 기다리므로 한 번만 더 묻는다. */
    private static final int ATTEMPTS = 2;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final DirectedWriteProperties properties;
    private final AgentProfileChanges profileChanges;
    private final ModelTierService modelTiers;
    private final AgentExecutionRepository executions;
    private final ExecutionEventRepository events;
    private final LoginJudgeExecutions judges;
    private final ModelAskRuns asks;
    private final JudgmentSessionCleanup cleanup;
    private final TransactionTemplate transactions;
    private final Clock clock;


    /**
     * 지시가 시킨 도구의 등록 이름이다. 빈 목록은 시키지 않았다는 답이다.
     *
     * <p>시간이 넘거나 답을 읽지 못하면 새 session 으로 한 번 더 묻는다. 도구를 부른 답은 바깥 글을 읽었을 수 있어 버리고 다시 묻지 않는다.
     *
     * @return 판단하지 못했으면 비어 있다
     */
    Optional<List<String>> judge(CurrentUser owner, Long agentId, DirectedWriteQuestion question, boolean evaluation) {
        for (int attempt = 1; attempt <= ATTEMPTS; attempt++) {
            Attempt asked = ask(owner, agentId, question, evaluation);
            if (asked.writes() != null || asked.calledTool()) {
                return Optional.ofNullable(asked.writes());
            }
        }
        return Optional.empty();
    }


    /**
     * 한 번 물은 결과다.
     *
     * @param writes 답. 받지 못했거나 버렸으면 null 이다
     */
    private record Attempt(List<String> writes, boolean calledTool) {
    }


    private Attempt ask(CurrentUser owner, Long agentId, DirectedWriteQuestion question, boolean evaluation) {
        Prepared prepared = profileChanges.locked(agentId, agent -> prepare(owner, agent, evaluation));
        AgentExecution execution = prepared.execution();
        Set<String> names = question.open().stream().map(ScheduledWriteTool::name).collect(Collectors.toSet());
        ModelAnswer<List<String>> answer = asks.ask(
            new ModelQuestion(execution, prepared.agent(), prepared.resolved().choice(), RunWait.LOGIN_JUDGMENT, properties.judgeTimeout(),
                UnfinishedRun.STOP, FAILED, FAILED),
            () -> command(owner, prepared, input(question)),
            runId -> {
            }, output -> parse(output, names));
        if (execution.hermesRunId() != null) {
            cleanup.purgeNow(execution, prepared.agent());
        }
        if (calledTool(execution.id())) {
            log.warn("시킨 쓰기의 판단이 도구를 불러 답을 버렸다 executionId={}", execution.id());
            return new Attempt(null, true);
        }
        if (answer.failureCode() != null) {
            log.warn("시킨 쓰기의 판단이 실패했다 executionId={} code={}", execution.id(), answer.failureCode());
            return new Attempt(null, false);
        }
        return new Attempt(answer.value(), false);
    }


    private record Prepared(Agent agent, AgentExecution execution, ResolvedModelTier resolved) {
    }


    private Prepared prepare(CurrentUser owner, Agent agent, boolean evaluation) {
        if (!agent.enabled() || agent.runtimeTarget().kind() != RuntimeKind.HERMES) {
            throw new IllegalStateException("directed write judge needs a ready hermes profile");
        }
        ResolvedModelTier resolved = modelTiers.ownerDetachedChoice(owner, agent, properties.judgeTier());
        ModelChoice choice = resolved.choice();
        AgentExecution saved = transactions.execute(status -> {
            AgentExecution execution = executions.save(AgentExecution.builder()
                .userId(owner.id())
                .agentId(agent.id())
                .profileName(agent.runtimeTarget().unit())
                .runtime(agent.runtimeTarget().kind())
                .costMode(agent.costMode())
                .startedAt(clock.instant())
                .hermesSessionId(RunSession.newDirectedWriteJudgeSession())
                .provider(choice.provider())
                .model(choice.model())
                .reasoningEffort(choice.reasoningEffort())
                .modelTier(resolved.tier() == null ? null : resolved.tier().name())
                .contextChars(0L)
                .fromUnattendedWork(true)
                .viewOnly(true)
                .quotaScope(resolved.quotaScope(evaluation))
                .status(ExecutionStatus.RUNNING)
                .build());
            // 판단 표시를 같이 커밋해 끝난 session 의 정리와 도구 기록이 이 줄을 찾게 한다
            judges.markJudge(execution.id());
            return execution;
        });
        return new Prepared(agent, saved, resolved);
    }


    private RunCommand command(CurrentUser owner, Prepared prepared, String input) {
        ModelChoice choice = prepared.resolved().choice();
        if (prepared.resolved().category() == null) {
            modelTiers.requireRunnable(owner, prepared.agent(), choice);
        }
        return new RunCommand(prepared.agent().runtimeTarget(), input, instructions(), prepared.execution().hermesSessionId(), choice.provider(),
            choice.model(), choice.reasoningEffort());
    }


    private boolean calledTool(Long executionId) {
        return !events.findByExecutionIdInAndEventTypeOrderByExecutionIdAscSequenceAsc(List.of(executionId), ExecutionEventType.TOOL_COMPLETED)
            .isEmpty();
    }


    static String input(DirectedWriteQuestion question) {
        ObjectNode input = JSON.createObjectNode();
        input.put("instruction", question.instruction());
        if (!question.requests().isEmpty()) {
            question.requests().forEach(input.putArray("requests")::add);
        }
        WriteTarget target = question.target();
        if (target != null && question.open().stream().anyMatch(ScheduledWriteTool::targeted)) {
            input.putObject("target").put("title", target.title()).put("tab", target.tab()).put("id", target.id());
        }
        ArrayNode tools = input.putArray("tools");
        for (ScheduledWriteTool tool : question.open()) {
            ObjectNode listed = tools.addObject().put("name", tool.name()).put("title", tool.title()).put("description", tool.description());
            if (tool.targeted()) {
                listed.put("writes_to_target", true);
            }
        }
        return JSON.writeValueAsString(input);
    }


    /**
     * {@code {"writes": [...]}} 를 읽는다. 목록에 없는 이름은 버린다.
     *
     * @throws IllegalArgumentException 약속한 모양이 아니다. 실행 줄이 실패로 닫힌다
     */
    static List<String> parse(String output, Set<String> open) {
        Optional<JsonNode> writes = ModelAnswerJson.object(output).map(root -> root.path("writes")).filter(JsonNode::isArray);
        List<String> directed = new ArrayList<>();
        for (JsonNode name : writes.orElseThrow(() -> new IllegalArgumentException("directed write answer has no list"))) {
            if (!name.isString()) {
                throw new IllegalArgumentException("directed write answer has a name that is not a string");
            }
            if (open.contains(name.asString()) && !directed.contains(name.asString())) {
                directed.add(name.asString());
            }
        }
        return List.copyOf(directed);
    }


    static String instructions() {
        try (InputStream in = DirectedWriteJudge.class.getResourceAsStream(INSTRUCTIONS_RESOURCE)) {
            if (in == null) {
                throw new IllegalStateException("missing " + INSTRUCTIONS_RESOURCE);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("cannot read " + INSTRUCTIONS_RESOURCE, ex);
        }
    }
}
