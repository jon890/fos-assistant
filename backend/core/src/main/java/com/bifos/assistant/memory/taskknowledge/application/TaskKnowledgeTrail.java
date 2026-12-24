package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.memory.taskknowledge.infra.TaskKnowledgeRepository;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookReadRef;
import java.util.stream.Collectors;
import java.util.List;
import java.time.Instant;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookFormat;
import com.bifos.assistant.usage.execution.application.ExecutionContextSourceWriter;
import com.bifos.assistant.usage.execution.application.dto.ContextSourceRef;
import com.bifos.assistant.usage.execution.application.ExecutionToolOutcomes;
import com.bifos.assistant.usage.execution.infra.ExecutionContextSourceRepository;
import java.util.HashSet;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 실행이 사용한 작업 지식과 직접 다룬 사이트의 참조만 남긴다. */
@Component
@RequiredArgsConstructor
public class TaskKnowledgeTrail {
    private final ServicePlaybooks playbooks;
    private final ExecutionContextSourceWriter sources;
    private final ExecutionToolOutcomes trees;
    private final ExecutionContextSourceRepository recorded;
    private final TaskKnowledgeRepository entries;


    public Set<String> readsOf(Long rootExecutionId) {
        return new HashSet<>(recorded.taskKnowledgeRefs(trees.treeIds(rootExecutionId)));
    }


    /**
     * 그 대화가 읽은 작업 지식이 모두 관리자가 검토한 공용 절이거나 사용자의 말인가. 주제 요령과 사이트에서 읽어 낸 제안에는 바깥 글이 섞였을 수 있다
     * ({@code docs/features/memory/task-knowledge/design.md} 의 DECISION10).
     *
     * @param since 이 시각부터 본다. null 이면 대화 전체다
     */
    public boolean onlyReviewedOrSpoken(Long userId, Long conversationId, Instant since) {
        List<String> refs = recorded.taskKnowledgeRefsInConversation(conversationId, since == null ? Instant.EPOCH : since).stream()
            .filter(ref -> PlaybookReadRef.parse(ref).isEmpty()).toList();
        Set<Long> memories = ids(refs, "memory:");
        Set<Long> proposals = ids(refs, "proposal:");
        // 그사이 지운 줄은 무엇이었는지 알 수 없어 바깥 글로 본다
        return (memories.isEmpty() || entries.overlayIds(userId, memories).size() == memories.size())
            && (proposals.isEmpty() || entries.proposals(proposals).stream().filter(row -> row.taskProposal().heard()).count() == proposals.size());
    }


    private static Set<Long> ids(List<String> refs, String prefix) {
        return refs.stream().filter(ref -> ref.startsWith(prefix))
            .map(ref -> Long.valueOf(ref.substring(prefix.length(), ref.indexOf('@')))).collect(Collectors.toSet());
    }


    public Set<String> visitedSites(Long rootExecutionId) {
        return Set.copyOf(recorded.taskKnowledgeSites(trees.treeIds(rootExecutionId)));
    }


    public void read(Long executionId, String ref, String version, String mode, String callId) {
        sources.append(executionId, new ContextSourceRef("TASK_KNOWLEDGE_READ", ref + "@" + version, mode, "UNKNOWN"), callId);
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
}
