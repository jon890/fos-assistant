package com.bifos.assistant.usage.execution.application;

import com.bifos.assistant.runtime.application.dto.RunEvent;
import com.bifos.assistant.runtime.application.dto.RunEventKind;
import com.bifos.assistant.usage.execution.application.dto.LiveRunRegistration;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 사건 스트림을 읽고 있는 실행에 Control Plane 이 만든 사건을 끼워 넣는다.
 *
 * <p>Hermes 는 plugin 이 막은 도구 호출에 시작과 완료 사건을 내지 않는다. 그래서 Control Plane 이 막은 호출은 작업 과정에 줄이
 * 없었다. 사건 번호는 스트림을 읽는 쪽이 실행마다 메모리에서 세므로 여기서 줄을 직접 저장하지 않는다. 스트림을 읽는 쪽이 받는 곳을
 * 맡겨 두면 그곳으로 사건을 넘겨 저장과 번호, 화면 중계를 런타임 사건과 같은 길로 하게 한다.
 *
 * <p>실행을 제출한 뒤 스트림을 열기 전에 막힌 호출은 {@link #HOLD} 동안 맡아 두었다가 받는 곳이 맡겨질 때 넘긴다. 그 안에 스트림을
 * 열지 않는 실행(끝났거나 다른 인스턴스가 읽는 실행)의 것은 버린다. 무엇이 실패해도 로그만 남기고 판정의 답을 건드리지 않는다.
 */
@Service
@Slf4j
public class LiveRunEvents {

    /** 같은 호출의 판정이 다시 와도 줄을 한 번만 넣으려고 기억하는 호출 수다. */
    static final int SHOWN_LIMIT = 1_000;

    /** 받는 곳이 맡겨지기 전에 온 막힌 호출을 맡아 두는 시간이다. 제출에서 스트림을 열기까지보다 넉넉하다. */
    static final Duration HOLD = Duration.ofMinutes(2);

    /** 맡아 두는 막힌 호출의 상한이다. 넘으면 가장 먼저 맡긴 실행의 것부터 버린다. */
    static final int HELD_LIMIT = 1_000;

    private final Clock clock;

    /** 받는 곳, 맡아 둔 호출, 이미 넣은 호출을 함께 고친다. 사건을 넘기는 일은 이 잠금 밖에서 한다. */
    private final Object lock = new Object();

    private final Map<Long, Consumer<RunEvent>> sinks = new HashMap<>();

    private final LinkedHashMap<Long, List<Held>> held = new LinkedHashMap<>();

    private final Map<String, Boolean> shown = new LinkedHashMap<>(16, 0.75f, false) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Boolean> eldest) {
            return size() > SHOWN_LIMIT;
        }
    };


    @Autowired
    public LiveRunEvents() {
        this(Clock.systemUTC());
    }


    LiveRunEvents(Clock clock) {
        this.clock = clock;
    }


    /**
     * 실행의 사건 스트림을 읽는 동안 사건을 받을 곳을 맡긴다. 받는 곳은 런타임 사건을 받는 곳과 같아야 한다. 스트림이 끝나면 돌려받은
     * 값을 닫는다. 그 전에 맡아 둔 막힌 호출은 여기서 차례대로 넘긴다.
     */
    public LiveRunRegistration open(Long executionId, Consumer<RunEvent> sink) {
        if (executionId == null || sink == null) {
            return new LiveRunRegistration(() -> {
            });
        }
        List<Held> waiting;
        synchronized (lock) {
            sinks.put(executionId, sink);
            waiting = held.remove(executionId);
        }
        if (waiting != null) {
            Instant now = clock.instant();
            waiting.stream().filter(call -> !call.expired(now)).forEach(call -> deliver(executionId, sink, call));
        }
        return new LiveRunRegistration(() -> {
            synchronized (lock) {
                sinks.remove(executionId, sink);
            }
        });
    }


    /**
     * Control Plane 이 막은 도구 호출을 그 실행의 작업 과정에 시작과 실패한 끝 두 사건으로 넣는다.
     *
     * @param executionId 그 호출을 한 실행
     * @param toolCallId 서명을 확인한 도구 호출 번호
     * @param toolName 서명을 확인한 등록 이름
     * @param summary 관리자에게만 보일 막은 까닭의 요약. 보안 검사의 까닭은 담지 않는다
     * @param callKey 같은 호출 번호를 다시 쓰는 런타임에서 다른 호출을 나누는 값(호출한 session, 도구, 인자 해시). 같은 호출의 판정이
     * 다시 오면 같은 값이다
     */
    public void showBlocked(Long executionId, String toolCallId, String toolName, String summary, String callKey) {
        if (executionId == null || toolName == null || toolCallId == null || toolCallId.isBlank()
            || toolCallId.length() > ExecutionEvent.TOOL_CALL_ID_LIMIT) {
            return;
        }
        Held call = new Held(toolCallId, toolName, summary, clock.instant().plus(HOLD));
        Consumer<RunEvent> sink;
        synchronized (lock) {
            if (shown.put(executionId + ":" + toolCallId + ":" + callKey, Boolean.TRUE) != null) {
                return;
            }
            sink = sinks.get(executionId);
            if (sink == null) {
                hold(executionId, call);
                log.debug("사건 스트림을 아직 열지 않은 실행이라 막힌 도구 줄을 맡아 둔다 executionId={}", executionId);
                return;
            }
        }
        deliver(executionId, sink, call);
    }


    /** 잠금 안에서 부른다. 시간이 지난 것과 상한을 넘은 것을 먼저 버린다. */
    private void hold(Long executionId, Held call) {
        Instant now = clock.instant();
        held.values().forEach(calls -> calls.removeIf(waiting -> waiting.expired(now)));
        held.values().removeIf(List::isEmpty);
        held.computeIfAbsent(executionId, key -> new ArrayList<>()).add(call);
        int count = held.values().stream().mapToInt(List::size).sum();
        var oldest = held.entrySet().iterator();
        while (count > HELD_LIMIT && oldest.hasNext()) {
            count -= oldest.next().getValue().size();
            oldest.remove();
        }
    }


    private static void deliver(Long executionId, Consumer<RunEvent> sink, Held call) {
        try {
            // 막힘 표시와 까닭 요약은 끝 사건에 담아 기록기가 바로 적는다. 도구 기록 장부는 거치지 않는다. 호출 번호를 다시 쓰는
            // 런타임에서 앞의 다른 줄에 붙지 않게 한다.
            sink.accept(RunEvent.blockedTool(RunEventKind.TOOL_STARTED, call.toolName(), call.toolCallId(), call.summary()));
            sink.accept(RunEvent.blockedTool(RunEventKind.TOOL_COMPLETED, call.toolName(), call.toolCallId(), call.summary()));
        } catch (RuntimeException ex) {
            log.warn("막힌 도구 줄을 넣지 못했다 executionId={}", executionId, ex);
        }
    }


    private record Held(String toolCallId, String toolName, String summary, Instant expiresAt) {
        boolean expired(Instant now) {
            return !now.isBefore(expiresAt);
        }
    }
}
