package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.runtime.application.dto.RunEvent;
import com.bifos.assistant.runtime.application.dto.RunEventKind;
import com.bifos.assistant.usage.execution.application.dto.LiveRunRegistration;
import com.bifos.assistant.usage.execution.application.dto.ToolTrace;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 사건 스트림을 읽고 있는 실행에 Control Plane 이 만든 사건을 끼워 넣는다.
 *
 * <p>Hermes 는 plugin 이 막은 도구 호출에 시작과 완료 사건을 내지 않는다. 그래서 Control Plane 이 막은 호출은 작업 과정에 줄이
 * 없었다. 사건 번호는 스트림을 읽는 쪽이 실행마다 메모리에서 세므로 여기서 줄을 직접 저장하지 않는다. 스트림을 읽는 쪽이 받는 곳을
 * 맡겨 두면 그곳으로 사건을 넘겨 저장과 번호, 화면 중계를 런타임 사건과 같은 길로 하게 한다.
 *
 * <p>스트림을 읽지 않는 실행(끝났거나 다른 인스턴스가 읽는 실행)에는 넣지 않고 버린다. 무엇이 실패해도 로그만 남기고 판정의 답을
 * 건드리지 않는다.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class LiveRunEvents {

    /** 같은 호출의 판정이 다시 와도 줄을 한 번만 넣으려고 기억하는 호출 수다. */
    static final int SHOWN_LIMIT = 1_000;

    private final ToolTraceWriter toolTraces;

    private final ConcurrentHashMap<Long, Consumer<RunEvent>> sinks = new ConcurrentHashMap<>();

    private final Map<String, Boolean> shown = new LinkedHashMap<>(16, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
            return size() > SHOWN_LIMIT;
        }
    };


    /**
     * 실행의 사건 스트림을 읽는 동안 사건을 받을 곳을 맡긴다. 받는 곳은 런타임 사건을 받는 곳과 같아야 한다. 스트림이 끝나면 돌려받은
     * 값을 닫는다.
     */
    public LiveRunRegistration open(Long executionId, Consumer<RunEvent> sink) {
        if (executionId == null || sink == null) {
            return new LiveRunRegistration(() -> {
            });
        }
        sinks.put(executionId, sink);
        return new LiveRunRegistration(() -> sinks.remove(executionId, sink));
    }


    /**
     * Control Plane 이 막은 도구 호출을 그 실행의 작업 과정에 시작과 실패한 끝 두 사건으로 넣는다.
     *
     * @param executionId 그 호출을 한 실행
     * @param toolCallId 서명을 확인한 도구 호출 번호
     * @param toolName 서명을 확인한 등록 이름
     * @param summary 관리자에게만 보일 막은 까닭의 요약. 보안 검사의 까닭은 담지 않는다
     */
    public void showBlocked(Long executionId, String toolCallId, String toolName, String summary) {
        try {
            if (executionId == null || toolName == null || toolCallId == null || toolCallId.isBlank()
                || toolCallId.length() > ExecutionEvent.TOOL_CALL_ID_LIMIT) {
                return;
            }
            Consumer<RunEvent> sink = sinks.get(executionId);
            if (sink == null) {
                log.debug("사건 스트림을 읽지 않는 실행이라 막힌 도구 줄을 넣지 않는다 executionId={}", executionId);
                return;
            }
            if (!firstShow(executionId, toolCallId)) {
                return;
            }
            sink.accept(RunEvent.blockedTool(RunEventKind.TOOL_STARTED, toolName, toolCallId));
            // 오류 종류와 요약은 도구 기록과 같은 길로 완료 줄에 붙인다. 완료 줄을 만들 때 장부에서 꺼낸다.
            toolTraces.receive(executionId, toolCallId, new ToolTrace(toolName, null, ExecutionEvent.BLOCKED_ERROR_TYPE, summary));
            sink.accept(RunEvent.blockedTool(RunEventKind.TOOL_COMPLETED, toolName, toolCallId));
        } catch (RuntimeException ex) {
            log.warn("막힌 도구 줄을 넣지 못했다 executionId={}", executionId, ex);
        }
    }


    private boolean firstShow(Long executionId, String toolCallId) {
        synchronized (shown) {
            return shown.put(executionId + ":" + toolCallId, Boolean.TRUE) == null;
        }
    }
}
