package com.bifos.assistant.mcp.application;

import com.bifos.assistant.chat.turn.application.TurnQuestions;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.port.UnaskedRootRuns;
import com.bifos.assistant.memory.domain.MemoryNegation;
import com.bifos.assistant.proactive.check.application.ProactiveCheckGuard;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.usage.execution.infra.ExecutionEventRepository;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * 모델이 남기는 기록을 바로 저장할지 정하는 판정 가운데 실행의 출처로 정하는 조건 1~5 다(ADR-20261204 / memory-direct-save). 계약은
 * {@code docs/features/memory/memory/README.md} 의 「바로 저장 판정」 이 갖는다. 민감도(조건 6, 7)와 상한은 저장하는 서비스가 본다.
 */
@Service
@RequiredArgsConstructor
public class McpCaptureJudge {
    /**
     * 바깥 글을 읽지 않는다고 보는 도구다. 실행이 이 밖의 도구를 시작했으면 {@code memory_remember} 를 바로 저장하지 않는다(ADR-20261204 / memory-direct-save).
     *
     * <p>{@code agent_status} 와 {@code agent_stop} 은 맡긴 실행의 답을 돌려주므로 넣지 않는다. 그 답에 바깥 글이 실릴 수 있다.
     * {@code skill_view} 도 넣지 않는다. 같은 toolset 의 {@code skill_manage} 가 다른 대화에서 읽은 글을 스킬에 써 둘 수 있다.
     * 할 일 제목을 돌려주는 {@code follow_up_list} 와 {@code follow_up_done} 도 넣지 않는다. 예약 작업의 실행이 바깥 글을 읽고 적은
     * 제목일 수 있다. {@code memory_search} 는 {@code memory_read} 와 같은 요청자의 기억만 돌려준다. 빠뜨리면 기억을 찾기만 한 대화도
     * 바깥 글을 읽은 대화가 되어 바로 저장하지 못하고 제안 카드에 「바깥 글」 표시가 붙는다. {@code tool_search} 와 {@code tool_describe} 는 도구 정의만 읽는다. 실행을 중계하는 {@code tool_call} 은 넣지 않는다.
     */
    static final Set<String> INTERNAL_TOOLS = Set.of(
        "mcp__fos_assistant__memory_read",
        "mcp__fos_assistant__memory_search",
        "mcp__fos_assistant__memory_remember",
        "mcp__fos_assistant__follow_up_propose",
        "mcp__fos_assistant__memory_forget",
        "mcp__fos_assistant__knowledge_write",
        "mcp__fos_assistant__knowledge_archive",
        "mcp__fos_assistant__agent_list",
        "mcp__fos_assistant__connector_list",
        "mcp__fos_assistant__connector_attach",
        "mcp__fos_assistant__task_list",
        "mcp__fos_assistant__task_create",
        "mcp__fos_assistant__task_update",
        "mcp__fos_assistant__task_set_state",
        "mcp__fos_assistant__task_delete",
        "mcp__fos_assistant__agent_delegate",
        "mcp__fos_assistant__artifact_write",
        "mcp__fos_assistant__file_space_put",
        "todo",
        "tool_search",
        "tool_describe");

    private final TurnQuestions turnQuestions;
    private final ExecutionEventRepository executionEvents;
    private final ProactiveCheckGuard checkGuard;
    private final List<UnaskedRootRuns> unaskedRootRuns;


    /**
     * 바로 저장 조건 가운데 실행의 출처로 정하는 것이다(ADR-20261204 / memory-direct-save). 민감도와 collection 과 상한은 저장하는 서비스가
     * 본다.
     *
     * <p>사람이 보낸 turn 의 루트 실행이어야 하고, 부정 표지가 질문과 본문에 함께 있거나 함께 없어야 한다(ADR-20261204 /
     * memory-direct-save). 모델이 본문을 다듬어도 되지만 「못 먹는다」 를 「좋아한다」 로 뒤집은 본문은 바로 저장하지 않는다.
     *
     * <p>바깥 글은 대화 단위로 본다. Hermes session 이 앞 turn 의 도구 결과와 맡긴 일의 결과를 이력으로 이어 가므로, 지금
     * 실행이 바깥 도구를 부르지 않았어도 앞 turn 에서 읽은 글이 이 호출을 시킬 수 있다. 그 판정은 호출한 쪽이 먼저 하고 기록에도 남긴다.
     */
    boolean directAllowed(McpCaller caller, AgentExecution origin, String content, String summary) {
        if (origin.parentExecutionId() != null || origin.conversationId() == null) {
            return false;
        }
        Optional<String> question = turnQuestions.questionOf(origin.id(), caller.user().id());
        if (question.isEmpty() || MemoryNegation.present(question.get()) != MemoryNegation.present(content)) {
            return false;
        }
        // 요약도 매 실행에 들어가므로 같은 대조를 한다. 요약이 없으면 대조하지 않는다
        if (summary != null && !summary.isEmpty()
            && MemoryNegation.present(question.get()) != MemoryNegation.present(summary)) {
            return false;
        }
        return !hasUnaskedRun(origin.conversationId());
    }


    /** 살펴보기에서 남기는 지식은 항상 사용자의 검토를 거친다. */
    boolean directKnowledgeAllowed(McpCaller caller, AgentExecution origin, String content) {
        return !checkGuard.isCheckTree(origin) && directAllowed(caller, origin, content, null);
    }


    /**
     * 조건 5. 예약 작업 turn(single-chat-ui 스펙 DECISION52)과 아침 브리핑 루트(DECISION50)는 세지 않는다. 바깥 글은 조건 4 가 따로
     * 본다. 예약 turn 을 알아볼 구현이 없으면 예약 turn 도 센다.
     */
    private boolean hasUnaskedRun(Long conversationId) {
        List<Long> unasked = turnQuestions.runsWithoutQuestion(conversationId);
        if (unasked.isEmpty()) {
            return false;
        }
        Set<Long> excluded = new HashSet<>(checkGuard.briefingRoots(unasked));
        unaskedRootRuns.forEach(runs -> excluded.addAll(runs.scheduledAmong(unasked)));
        return !excluded.containsAll(unasked);
    }


    /**
     * 조건 4. 따로 계산해 기록에도 남긴다. 승인 카드가 바깥 글을 읽은 대화의 제안인지 보인다. 기본 대화의 옮긴 줄을 답장으로 집은 대화도
     * 바깥 글을 읽은 대화다. 그 줄의 원문을 만든 도구 사건은 다른 대화에 있다(single-chat-ui 설계 DECISION3).
     *
     * <p>기본 대화는 지금 Hermes session 의 첫 실행부터 본다. 아침 브리핑이 메일을 읽은 날은 그날 내내 제안이고, 다음 날 새 session 에서는
     * 바로 저장된다(single-chat-ui 스펙 REQ12, 사용자 2026-11-30). 그 밖의 대화는 대화 전체를 본다.
     */
    boolean externalRead(Long conversationId) {
        Instant since = turnQuestions.externalReadSince(conversationId).orElse(null);
        boolean toolStarted = since == null
            ? executionEvents.existsOutsideToolStartInConversation(conversationId, INTERNAL_TOOLS)
            : executionEvents.existsOutsideToolStartInConversationSince(conversationId, since, INTERNAL_TOOLS);
        return toolStarted || turnQuestions.repliedToTransfer(conversationId, since);
    }
}
