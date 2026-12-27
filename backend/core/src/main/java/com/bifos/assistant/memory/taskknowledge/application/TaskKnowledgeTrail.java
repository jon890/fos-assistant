package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.stream.Collectors;
import java.util.List;
import java.time.Instant;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.usage.execution.application.ExecutionContextSourceWriter;
import com.bifos.assistant.usage.execution.application.dto.ContextSourceRef;
import com.bifos.assistant.usage.execution.application.ExecutionToolOutcomes;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.domain.ExecutionContextSource;
import com.bifos.assistant.usage.execution.infra.repository.ExecutionContextSourceRepository;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import com.bifos.assistant.usage.execution.infra.projection.TaskKnowledgeReadRow;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 실행이 사용한 작업 지식과 직접 다룬 사이트의 참조만 남긴다. */
@Component
@RequiredArgsConstructor
public class TaskKnowledgeTrail {
    /** Hermes 가 도구 시작 사건에 적는 읽기 도구의 이름이다. */
    public static final String READ_TOOL = McpToolName.TASK_KNOWLEDGE_READ.runName();
    private static final String READ = "TASK_KNOWLEDGE_READ";
    private static final String INTERNAL = "internal";
    private static final String EXTERNAL = "external";

    private final ServicePlaybooks playbooks;
    private final ExecutionContextSourceWriter sources;
    private final ExecutionToolOutcomes trees;
    private final ExecutionContextSourceRepository recorded;
    private final ExecutionEventRepository events;


    public Set<String> readsOf(Long rootExecutionId) {
        return new HashSet<>(recorded.taskKnowledgeRefs(trees.treeIds(rootExecutionId)));
    }


    /** 지금 실행이 이어받은 session 이 앞 답에서 읽은 참조다. 하위 에이전트만 읽은 것과 중지되거나 실패한 실행이 읽은 것은 뺀다. 대화가 없는 실행이면 비어 있다. */
    public Set<String> readsCarriedInto(AgentExecution origin) {
        if (origin.conversationId() == null || origin.hermesSessionId() == null) {
            return Set.of();
        }
        return carried(recorded.taskKnowledgeReadsInSession(origin.conversationId(), origin.hermesSessionId()));
    }


    /**
     * 지금 실행이 이어 가는 앞 실행들이 읽은 참조다. 같은 session 이 아니면 읽은 글이 지금 입력에 없으므로 뺀다. 하위 에이전트만 읽은 것과 중지되거나 실패한 실행이
     * 읽은 것도 뺀다.
     */
    public Set<String> readsCarriedFrom(AgentExecution origin, Set<Long> before) {
        if (before.isEmpty() || origin.conversationId() == null || origin.hermesSessionId() == null) {
            return Set.of();
        }
        return carried(recorded.taskKnowledgeReadsOfRuns(before, origin.conversationId(), origin.hermesSessionId()));
    }


    /** 그 대화가 읽은 참조다. 앞 답에서 읽은 제안대로 이어서 일하다 막힌 것도 적을 때 쓴다. 중지되거나 실패한 실행이 읽은 것은 뺀다. */
    public Set<String> readsInConversation(Long conversationId) {
        return new HashSet<>(recorded.refsInConversation(conversationId, READ));
    }


    /**
     * 그 대화가 읽은 참조를 중지되거나 실패한 실행의 것까지 낸다. 다음 답이 그 맥락을 이어받아 새 제안에 옮겨 적었을 수 있는지 볼 때 쓴다.
     *
     * @param since 이 시각부터 본다. null 이면 대화 전체다
     */
    public Set<String> allReadsInConversation(Long conversationId, Instant since) {
        return new HashSet<>(recorded.refsInConversationOfAnyStatus(conversationId, READ, since == null ? Instant.EPOCH : since));
    }


    /**
     * 그 대화의 작업 지식 읽기가 모두 바깥 글 없이 끝났는가. 읽을 때 남긴 값으로 정하므로 그 뒤 주인이 고치거나 제안이 닫혀도 바뀌지 않는다
     * ({@code docs/features/memory/task-knowledge/design.md} 의 "바깥 글을 읽었는지 세는 법").
     *
     * <p>호출 id 는 실행 사이에서 겹칠 수 있어 실행 번호와 함께 짝짓는다. 시작한 호출보다 남긴 줄이 적으면 기록이 실패한 것이라 바깥 글로 본다.
     *
     * @param since 이 시각부터 본다. null 이면 대화 전체다
     */
    public boolean readOnlyInternal(Long conversationId, Instant since) {
        Instant from = since == null ? Instant.EPOCH : since;
        List<ExecutionContextSource> origins = recorded.taskKnowledgeOriginsInConversation(conversationId, from);
        if (origins.stream().anyMatch(row -> !INTERNAL.equals(row.sourceRef()))) {
            return false;
        }
        Map<ReadCall, Long> internal = origins.stream()
            .collect(Collectors.groupingBy(row -> new ReadCall(row.executionId(), row.toolCallId()), Collectors.counting()));
        return events.toolStartsInConversation(conversationId, from, READ_TOOL).stream()
            .collect(Collectors.groupingBy(event -> new ReadCall(event.executionId(), event.toolCallId()), Collectors.counting()))
            .entrySet().stream()
            .allMatch(started -> started.getKey().callId() != null && internal.getOrDefault(started.getKey(), 0L) >= started.getValue());
    }


    /** 읽기 호출 하나가 돌려준 글에 바깥 글이 섞였을 수 있는지를 남긴다. 호출마다 한 줄이다. */
    public void origin(Long executionId, boolean external, String callId) {
        sources.append(executionId, new ContextSourceRef("TASK_KNOWLEDGE_ORIGIN", external ? EXTERNAL : INTERNAL, "NONE", "UNKNOWN"), callId);
    }


    public Set<String> visitedSites(Long rootExecutionId) {
        return Set.copyOf(recorded.taskKnowledgeSites(trees.treeIds(rootExecutionId)));
    }


    public void read(Long executionId, String ref, String version, String mode, String callId) {
        sources.append(executionId, new ContextSourceRef(READ, ref + "@" + version, mode, "UNKNOWN"), callId);
    }


    /** 하위 에이전트가 읽은 공용 참조다. {@link #read} 의 줄은 부모 실행에 남으므로, 부모 session 이 읽은 것과 가리려고 같은 참조와 호출 id 로 따로 남긴다. */
    public void readBySubagent(Long executionId, String ref, String version, String callId) {
        sources.append(executionId, new ContextSourceRef("TASK_KNOWLEDGE_SUBAGENT", ref + "@" + version, "NONE", "UNKNOWN"), callId);
    }


    public void visitHost(Long executionId, String host) {
        playbooks.siteKey(host).ifPresent(site -> visit(executionId, site));
    }


    /**
     * 화면 도구가 성공했다. 그 사이트와 함께 브라우저 공통 요령에서도 일한 것으로 남긴다. 공통 요령 고침 제안은 화면 도구를 쓴 트리에서만 받는다
     * ({@code docs/features/browser/browser-playbook/design.md} 의 DECISION8).
     */
    public void visitScreen(Long executionId, String host) {
        visitHost(executionId, host);
        visit(executionId, PlaybookFormat.COMMON);
    }


    public void visitConnector(Long executionId, String connector) {
        playbooks.sitesForConnector(connector).forEach(site -> visit(executionId, site));
    }


    private void visit(Long executionId, String site) {
        sources.appendOnce(executionId, new ContextSourceRef("TASK_SITE_VISIT", site, "NONE", "UNKNOWN"));
    }


    private record ReadCall(Long executionId, String callId) {
    }


    /** 중지되거나 실패한 실행이 읽은 것을 빼고 참조만 남긴다. */
    private static Set<String> carried(List<TaskKnowledgeReadRow> rows) {
        return rows.stream().filter(TaskKnowledgeReadRow::carried).map(TaskKnowledgeReadRow::ref).collect(Collectors.toSet());
    }
}
