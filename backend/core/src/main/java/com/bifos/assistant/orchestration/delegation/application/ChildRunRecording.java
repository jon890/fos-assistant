package com.bifos.assistant.orchestration.delegation.application;

import com.bifos.assistant.runtime.application.dto.RunEventKind;
import com.bifos.assistant.usage.execution.domain.AgentExecution;
import java.io.Closeable;
import java.util.HashMap;
import java.util.Map;

/** {@link ChildRunEvents} 가 실행 하나를 기록하는 상태와, 그 상태로 사건을 더 받을지 정하는 판정이다. 필드는 이 객체를 잠근 채 읽고 쓴다. */
final class ChildRunRecording {
    final AgentExecution execution;
    int next = 1;
    boolean closed;
    boolean streamEnded;
    boolean terminalSeen;
    Closeable stream;
    Thread streamThread;
    /** 결과 확정 뒤 도구 완료를 계속 받는 동안만 값이 있다. */
    Long drainDeadline;
    boolean drainIncomplete;
    /** 호출 번호마다 남은 시작의 수다. 0 이면 완료를 이미 받았다. */
    final Map<String, Integer> pendingTools = new HashMap<>();


    ChildRunRecording(AgentExecution execution) {
        this.execution = execution;
    }


    boolean hasAllEvents() {
        return terminalSeen && pendingTools.values().stream().allMatch(remaining -> remaining == 0);
    }


    boolean acceptsLateTool(RunEventKind kind, Integer pending) {
        // 호출 번호를 재사용하는 런타임에서 앞서 기록한 시작을 하나로 특정할 수 있어야 한다.
        if (kind == RunEventKind.TOOL_COMPLETED && pending != null && pending == 1) {
            return true;
        }
        if (kind == RunEventKind.TOOL_STARTED || kind == RunEventKind.TOOL_COMPLETED
            || kind == RunEventKind.SUBAGENT_STARTED || kind == RunEventKind.SUBAGENT_COMPLETED) {
            drainIncomplete = true;
        }
        return false;
    }


    boolean acceptsEvents() {
        synchronized (this) {
            return !streamEnded && (!closed || isDraining());
        }
    }


    boolean isDraining() {
        return drainDeadline != null && drainDeadline - System.nanoTime() > 0;
    }
}
