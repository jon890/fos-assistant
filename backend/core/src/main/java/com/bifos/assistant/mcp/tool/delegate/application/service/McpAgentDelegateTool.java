package com.bifos.assistant.mcp.tool.delegate.application.service;

import com.bifos.assistant.orchestration.delegation.domain.DelegationGuidance;
import com.bifos.assistant.chat.attachment.application.dto.SentTextHandover;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.dto.ToolVariant;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.tool.delegate.application.dto.AgentDelegateArguments;
import com.bifos.assistant.mcp.tool.delegate.application.dto.DelegatedWork;
import com.bifos.assistant.mcp.tool.delegate.application.support.DelegationCalls;
import com.bifos.assistant.mcp.tool.delegate.application.support.SingleDelegations;
import com.bifos.assistant.mcp.tool.delegate.application.support.WorkStates;
import com.bifos.assistant.orchestration.delegation.config.DelegationProperties;
import com.bifos.assistant.orchestration.subtask.application.dto.WorkLine;
import com.bifos.assistant.orchestration.subtask.domain.type.SubtaskStatus;
import com.bifos.assistant.orchestration.work.application.DelegationWaiter;
import com.bifos.assistant.orchestration.work.application.WorkDelegations;
import com.bifos.assistant.orchestration.work.application.dto.WorkCreated;
import com.bifos.assistant.orchestration.work.application.dto.WorkOrigin;
import com.bifos.assistant.orchestration.work.application.dto.WorkWait;
import com.bifos.assistant.shared.config.LiveProperties;
import com.bifos.assistant.shared.domain.type.McpToolName;
import com.bifos.assistant.usage.execution.domain.DelegationKey;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 일 하나를 맡기는 도구 {@code agent_delegate} 다(docs/features/agent/multi-task-card/design.md 의 "맡기는 도구").
 *
 * <p>사람의 turn 과 결과 답 자동 turn 의 루트가 맡기면 하위 작업 하나인 일을 만들고 일 단위로 기다린다. 그 밖(하위 작업 안의 손자, 먼저 살펴보기, 사람이 없는 실행)은
 * {@link SingleDelegations} 로 실행 하나를 맡긴다(설계 DECISION14).
 */
@Component
@RequiredArgsConstructor
public class McpAgentDelegateTool implements McpTool<AgentDelegateArguments> {
    private final SingleDelegations singles;
    private final WorkStates states;
    private final WorkDelegations works;
    private final DelegationWaiter waiter;
    private final DelegationCalls calls;
    private final LiveProperties<DelegationProperties> properties;


    @Override
    public McpToolName name() {
        return McpToolName.AGENT_DELEGATE;
    }


    @Override
    public int order() {
        return 31;
    }


    @Override
    public Class<AgentDelegateArguments> arguments() {
        return AgentDelegateArguments.class;
    }


    /** 설명이 결과를 기다리는 상한과 계획 카드 설정에 따라 달라진다. */
    @Override
    public ToolVariant variant() {
        DelegationProperties current = properties.current();
        long waitSeconds = current.delegateWaitMax().toSeconds();
        boolean waits = waitSeconds > 0;
        Stream<String> parts = Stream.of(waits ? "wait" : "nowait", "rules", waits ? "wait.end" : "nowait.end");
        return ToolVariant.builder().fills(ToolVariant.fill("waitSeconds", waitSeconds)).shared(List.of(DelegationCalls.TIER))
            .parts(current.planPreview() ? Stream.concat(parts, Stream.of("plan")).toList() : parts.toList()).build();
    }


    @Override
    public McpToolResult call(McpCaller caller, AgentDelegateArguments arguments) {
        SentTextHandover sent = arguments.handsUserMessage() ? calls.handOver(caller, arguments.agentCode()) : null;
        if (sent != null && !sent.accepted()) {
            return DelegationCalls.handoverFailure(sent);
        }
        String prefix = sent == null ? "" : sent.prefix();
        DelegationKey key = DelegationCalls.keyOf(caller);
        if (works.kindOf(caller.originExecution()) != WorkOrigin.WORK) {
            return singles.delegate(caller, key, arguments, prefix);
        }
        Map<String, String> handovers = prefix.isEmpty() ? Map.of() : Map.of(arguments.agentCode(), prefix);
        DelegationGuidance guidance = arguments.guidance();
        WorkCreated created = guidance == null
            ? works.createSingle(caller.user(), caller.originExecution(), DelegationCalls.workKey(key), arguments.agentCode(), arguments.task(), arguments.title(),
                arguments.modelTier(), handovers)
            : works.createSingle(caller.user(), caller.originExecution(), DelegationCalls.workKey(key), arguments.agentCode(), arguments.task(), arguments.title(),
                arguments.modelTier(), handovers, guidance);
        return created.accepted() ? delegated(caller, created, arguments.waitsForResult()) : DelegationCalls.refusal(created);
    }


    private McpToolResult delegated(McpCaller caller, WorkCreated created, boolean wait) {
        Long subtaskId = created.subtaskIds().getFirst();
        WorkWait waited = wait ? waiter.awaitWork(caller.originExecution(), created.workId()) : null;
        List<WorkLine> lines = waited != null && waited.waited() ? waited.lines() : states.attached(caller, created.workId());
        WorkLine line = lines.stream().filter(it -> it.subtaskId().equals(subtaskId)).findFirst().orElse(lines.getFirst());
        boolean failed = line.status() == SubtaskStatus.FAILED;
        return McpToolResult.json(DelegatedWork.builder().workId(created.workId()).subtaskId(subtaskId).executionId(line.executionId()).status(line.status())
            .error(failed ? line.result() : null).output(failed ? null : line.result()).questions(line.asking())
            .waitingFor(states.waitingFor(lines).orElse(null))
            .note(states.note(created.workId(), waited, lines).orElse(null)).build());
    }
}
