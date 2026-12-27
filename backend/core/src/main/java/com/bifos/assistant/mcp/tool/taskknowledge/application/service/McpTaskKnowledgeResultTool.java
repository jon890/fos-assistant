package com.bifos.assistant.mcp.tool.taskknowledge.application.service;

import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.Objects;
import com.bifos.assistant.mcp.tool.taskknowledge.application.dto.TaskKnowledgeResultArguments;
import com.bifos.assistant.mcp.registry.application.dto.McpToolResult;
import com.bifos.assistant.mcp.registry.application.port.McpTool;
import com.bifos.assistant.mcp.domain.McpToolRule;
import java.util.ArrayList;
import com.bifos.assistant.memory.taskknowledge.domain.PlaybookReadRef;
import com.bifos.assistant.memory.taskknowledge.application.OwnTaskProposals;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledgeTrail;
import com.bifos.assistant.memory.taskknowledge.application.TaskProposalWriter;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.shared.util.ToolFailureText;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;

/** 읽은 작업 지식을 따라 한 결과를 남기는 도구다. */
@Component
@Slf4j
@RequiredArgsConstructor
public class McpTaskKnowledgeResultTool implements McpTool<TaskKnowledgeResultArguments> {
    private final OwnTaskProposals ownProposals;
    private final TaskKnowledge knowledge;
    private final TaskKnowledgeTrail trail;
    private final TaskProposalWriter proposals;


    @Override
    public McpToolName name() {
        return McpToolName.TASK_KNOWLEDGE_RESULT;
    }


    @Override
    public int order() {
        return 620;
    }


    @Override
    public String lead() {
        return "Record whether the task knowledge you followed actually worked.";
    }


    @Override
    public Set<McpToolRule> rules() {
        return Set.of(McpToolRule.WRITES_MEMORY);
    }


    @Override
    public Class<TaskKnowledgeResultArguments> arguments() {
        return TaskKnowledgeResultArguments.class;
    }


    /** 검토 전 제안의 막힘은 까닭 없이도 먼저 적는다. 공용 절의 막힘은 관리자가 고칠 수 있게 까닭을 받아야 적는다. */
    @Override
    public McpToolResult call(McpCaller caller, TaskKnowledgeResultArguments arguments) {
        List<String> refs = arguments.refs().stream().distinct().toList();
        boolean followed = arguments.outcome() == TaskKnowledgeResultArguments.Outcome.FOLLOWED;
        String reason = Objects.requireNonNullElse(arguments.reason(), "");
        int count = 0;
        List<String> notes = new ArrayList<>();
        try {
            var origin = caller.originExecution();
            Set<String> treeReads = trail.readsOf(origin.treeRootId());
            Set<String> reads = new HashSet<>(treeReads);
            reads.addAll(trail.readsCarriedInto(origin));
            Set<String> proposalReads = new HashSet<>(reads);
            if (origin.conversationId() != null) {
                proposalReads.addAll(trail.readsInConversation(origin.conversationId()));
            }
            count = ownProposals.record(caller.user(), proposalReads, refs, followed);
            if (!followed && refs.stream().anyMatch(ref -> reads.contains(ref) && sharedSection(ref))) {
                Optional<ToolFailureText> problem = reasonProblem(caller, reason, count);
                if (problem.isPresent()) {
                    return McpToolResult.failed(problem.get());
                }
            }
            var usage = knowledge.record(caller.user(), reads, refs, followed);
            count += usage.changed();
            proposals.recordBlocks(caller.user(), origin.treeRootId(), usage.blocked(), reason);
            List<String> unread = refs.stream().filter(ref -> !(OwnTaskProposals.proposal(ref) ? proposalReads : reads).contains(ref)).toList();
            if (!unread.isEmpty()) {
                notes.add("읽은 기록이 없어 적지 않은 ref: " + String.join(", ", unread) + ". task_knowledge_read 로 다시 읽고 받은 ref 로 부른다.");
            }
            // 앞 답에서 읽은 제안까지 보면 써 보지 않은 제안을 답마다 되풀이해 알린다.
            List<String> unreported = ownProposals.unreported(caller.user(), treeReads, refs);
            if (!unreported.isEmpty()) {
                notes.add("읽은 검토 전 제안 가운데 이번에 결과를 받지 않은 것: " + String.join(", ", unreported)
                    + ". 그대로 하다 막혔고 아직 적지 않았으면 그 ref 로 failed 를 쓴다. 써 보지 않았으면 그대로 둔다.");
            }
        } catch (DataAccessException | ApiException e) {
            log.warn("작업 지식 사용 결과 저장 실패 executionId={} type={}", caller.executionId(), e.getClass().getSimpleName());
        }
        notes.addFirst("표시를 바꾼 작업 지식은 " + count + "개다.");
        return McpToolResult.text(String.join("\n", notes));
    }


    private static boolean sharedSection(String ref) {
        return PlaybookReadRef.parse(ref).filter(PlaybookReadRef::isFile).filter(item -> !item.isIndex()).isPresent();
    }


    /** @param recorded 이미 적은 검토 전 제안 수 */
    private Optional<ToolFailureText> reasonProblem(McpCaller caller, String reason, int recorded) {
        String done = recorded > 0 ? " 검토 전 제안의 막힘은 적었다." : "";
        if (reason.isEmpty()) {
            return Optional.of(ToolFailureText.alternative("공용 절의 막힘을 적지 않았다. reason 이 없다." + done,
                "막힌 화면과 까닭을 한 문장으로 reason 에 적어 같은 refs 로 다시 부른다"));
        }
        try {
            proposals.requireBlockReason(caller.user(), reason);
            return Optional.empty();
        } catch (ApiException ex) {
            if (ex.code() != ErrorCode.TASK_KNOWLEDGE_PROPOSAL_PRIVATE && ex.code() != ErrorCode.TASK_KNOWLEDGE_PROPOSAL_INVALID) {
                throw ex;
            }
            return Optional.of(ToolFailureText.alternative("공용 절의 막힘을 적지 않았다. " + ex.getMessage() + done,
                "개인 정보를 빼고 막힌 화면과 까닭만 reason 에 적어 한 번 다시 부른다. 또 걸리면 남기지 않는다"));
        }
    }
}
