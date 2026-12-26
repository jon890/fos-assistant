package com.bifos.assistant.mcp.application.dto;

import com.bifos.assistant.orchestration.subtask.domain.BrowserTurnKeys;
import com.bifos.assistant.browser.domain.BrowserKey;
import com.bifos.assistant.browser.application.dto.BrowserTabScope;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import com.bifos.assistant.memory.application.dto.MemoryAccess;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Function;

/**
 * MCP 도구 호출 하나의 요청자를 정한 결과다.
 *
 * <p>셋은 늘 있다. 사용자가 걸린 MCP 호출은 이 셋 없이 도구에 닿지 못한다.
 *
 * @param user 이 호출을 그 사람의 권한으로 돌릴 사용자. origin 실행의 사용자다
 * @param originExecution 이 호출의 session 을 낳은 FOS 실행. 끝난 실행일 수 있지만 그 실행이나 루트 실행이 {@code CANCELLED} 인 것은 아니다
 * @param context 서명을 확인한 {@code _fos_ctx}
 * @param organizeCollections 하루 정리 트리의 호출이면 그 실행의 collection 집합이다. 범위를 모르면 빈 집합이라 쓰기를 모두 거절한다. 아니면 null 이다
 * @param fromUnattendedWork 사람이 시작하지 않은 일에서 나온 실행의 호출인가. 기억 도구가 습관 문서와 묶음을 다루는지와, 할 일 도구의 결과 글에 습관을
 * 남길지 보라는 문장을 붙이는지, 기억을 읽기만 하는 결과 답에서 묶음 쓰기를 예외로 여는지를 정한다
 */
public record McpCaller(CurrentUser user, AgentExecution originExecution, McpCallContext context, Set<String> organizeCollections,
    boolean fromUnattendedWork) {

    public McpCaller {
        Objects.requireNonNull(user, "user");
        Objects.requireNonNull(originExecution, "originExecution");
        Objects.requireNonNull(context, "context");
        organizeCollections = organizeCollections == null ? null : Set.copyOf(organizeCollections);
    }


    /** 어떤 일에서 나온 실행인지 모르는 채 만든다. 모르면 사람이 시작하지 않은 일로 본다. */
    public McpCaller(CurrentUser user, AgentExecution originExecution, McpCallContext context) {
        this(user, originExecution, context, true);
    }


    public McpCaller(CurrentUser user, AgentExecution originExecution, McpCallContext context, boolean fromUnattendedWork) {
        this(user, originExecution, context, null, fromUnattendedWork);
    }


    /** 하루 정리 트리의 호출로 본다. 그 실행의 collection 집합만 기억 도구로 다룬다(ADR-20261214 / memory-organize-all-areas). */
    public McpCaller organizing(Set<String> collections) {
        return new McpCaller(user, originExecution, context, collections, fromUnattendedWork);
    }


    /** 예약 실행에서 시작한 일은 맡겨도 사람이 없는 실행이다. 루트가 사라졌으면 안전하게 거절한다. */
    public boolean unattended(Function<Long, Optional<AgentExecution>> lookup) {
        if (originExecution.unattended()) {
            return true;
        }
        Long root = originExecution.treeRootId();
        return root != null && !root.equals(executionId()) && lookup.apply(root).map(AgentExecution::unattended).orElse(true);
    }


    /** 하루 정리 트리의 호출인가. */
    public boolean organizing() {
        return organizeCollections != null;
    }


    /**
     * 기억 도구의 접근 범위다. 하루 정리 트리면 그 collection 집합의 개인 기억이고, 아니면 요청자의 모든 영역이다.
     * 사람이 시작하지 않은 일의 호출이면 습관 문서와 묶음을 뺀다.
     *
     * @param accessOf 요청자와 에이전트 번호로 접근 범위를 내는 함수
     */
    public MemoryAccess memoryAccess(BiFunction<CurrentUser, Long, MemoryAccess> accessOf) {
        return organizing() ? MemoryAccess.organize(organizeCollections) : accessOf.apply(user, originExecution.agentId()).startedBy(fromUnattendedWork);
    }


    /** 로그에 적을 origin 실행 번호다. */
    public Long executionId() {
        return originExecution.id();
    }


    /** 이 호출이 쓰는 브라우저다. origin 실행이 맡은 일의 것이다. */
    public BrowserKey browserKey() {
        return new BrowserKey(user.id(), BrowserTurnKeys.of(originExecution));
    }


    public BrowserTabScope browserTabScope() {
        return new BrowserTabScope(originExecution.conversationId(), originExecution.subtaskId());
    }
}
