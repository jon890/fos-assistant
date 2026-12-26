package com.bifos.assistant.chat.conversation.application;

import com.bifos.assistant.chat.conversation.application.dto.MemoryUse;
import com.bifos.assistant.chat.conversation.application.dto.MemoryUseReaction;
import com.bifos.assistant.chat.conversation.infra.ChatMessageRepository;
import com.bifos.assistant.feedback.application.DecisionFeedbackRecorder;
import com.bifos.assistant.feedback.application.dto.FeedbackEntry;
import com.bifos.assistant.feedback.domain.type.FeedbackActor;
import com.bifos.assistant.feedback.domain.type.FeedbackSubjectType;
import com.bifos.assistant.memory.application.AcceptedMemoryLookup;
import com.bifos.assistant.memory.application.MemoryService;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.usage.execution.application.dto.ExecutionMemoryRef;
import com.bifos.assistant.usage.execution.application.ExecutionMemoryRefs;
import java.time.Clock;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 대화의 답마다 그 실행이 {@code memory_read} 로 본문을 읽은 기억을 지금 볼 수 있는 것만 제목과 함께 낸다(ADR-20261008 /
 * memory-facts). 조립이 넣은 기억은 내지 않는다(사용자 결정 2026-11-21).
 *
 * <p>실행 당시의 권한이 아니라 지금 권한으로 거른다. 지운 항목, 남의 항목, 되돌려 제안으로 돌아간 항목은 빠진다. 본문은 내지
 * 않는다.
 */
@Service
@RequiredArgsConstructor
public class MemoryUseService {

    private final ChatMessageRepository messages;
    private final ExecutionMemoryRefs refs;
    private final AcceptedMemoryLookup accepted;
    private final MemoryService memoryService;
    private final DecisionFeedbackRecorder feedback;
    private final Clock clock;


    /** 답 실행 번호 오름차순으로, 한 실행 안에서는 읽은 순서로 낸다. */
    @Transactional(readOnly = true)
    public List<MemoryUse> usesOf(CurrentUser user, Long conversationId) {
        return usesAmong(user, messages.findAssistantExecutionIds(conversationId));
    }


    /**
     * {@link #usesOf(CurrentUser, Long)} 를 그 실행들로 좁힌다. 그 대화 답 줄의 실행이 아닌 번호는 뺀다. 나눠 받은 이력이 받은 답의 실행만 묻는다
     * (chat-paging 스펙 REQ7).
     */
    @Transactional(readOnly = true)
    public List<MemoryUse> usesOf(CurrentUser user, Long conversationId, Collection<Long> executionIds) {
        return executionIds.isEmpty() ? List.of() : usesAmong(user, messages.findAssistantExecutionIdsAmong(conversationId, executionIds));
    }


    private List<MemoryUse> usesAmong(CurrentUser user, List<Long> executionIds) {
        if (executionIds.isEmpty()) {
            return List.of();
        }
        List<ExecutionMemoryRef> found = refs.readOf(executionIds);
        if (found.isEmpty()) {
            return List.of();
        }
        Set<Long> memoryIds = found.stream().map(ExecutionMemoryRef::memoryId).collect(Collectors.toSet());
        Map<Long, Memory> visible = accepted.acceptedReadableAmong(user, memoryIds);
        Map<Long, MemoryAccess> accesses = new HashMap<>();
        List<MemoryUse> uses = new ArrayList<>();
        for (ExecutionMemoryRef ref : found) {
            Memory memory = visible.get(ref.memoryId());
            if (memory != null && readable(user, accesses, ref, memory)) {
                uses.add(new MemoryUse(
                    ref.executionId(), memory.id(), memory.title(), memory.scope(), ref.toolCallIds()));
            }
        }
        return uses;
    }


    /**
     * 「참고한 기억」 의 항목 단추 하나를 판단 피드백 사건으로 남긴다(ADR-20261015 / memory-maintenance). 기억 내용과 주입은 바꾸지 않는다.
     *
     * <p>그 대화의 그 답이 지금 보이는 목록에 그 기억을 실었을 때만 받는다. 남의 기억이나 그 답이 쓰지 않은 기억을 가리키면 없는 것과 같은
     * 응답이다. 열쇠는 {@code memory:<번호>}, {@code subject_version} 은 누른 때의 revision 번호, 실행은 그 답의 실행이다.
     */
    @Transactional(readOnly = true)
    public void react(
        CurrentUser user, Long conversationId, Long executionId, Long memoryId, MemoryUseReaction reaction) {
        boolean used = usesOf(user, conversationId).stream()
            .anyMatch(use -> use.executionId().equals(executionId) && use.memoryId().equals(memoryId));
        Memory memory = used ? accepted.acceptedReadableAmong(user, Set.of(memoryId)).get(memoryId) : null;
        if (memory == null) {
            throw new ApiException(ErrorCode.MEMORY_NOT_FOUND, "no such memory use");
        }
        feedback.record(
            FeedbackEntry.of(user.id(), FeedbackSubjectType.MEMORY, memoryId, reaction.eventType(), FeedbackActor.USER, clock.instant())
                .conversation(conversationId)
                .originExecution(executionId)
                .version(Integer.toString(memory.revision())));
    }


    /** 읽은 항목은 그 실행의 에이전트가 지금 읽을 수 있을 때만 낸다. 에이전트마다 접근 범위를 한 번만 읽는다. */
    private boolean readable(CurrentUser user, Map<Long, MemoryAccess> accesses, ExecutionMemoryRef ref, Memory memory) {
        if (ref.agentId() == null) {
            return false;
        }
        MemoryAccess access = accesses.computeIfAbsent(ref.agentId(), agentId -> memoryService.accessOf(user, agentId));
        return memoryService.readableByTool(memory, access);
    }
}
