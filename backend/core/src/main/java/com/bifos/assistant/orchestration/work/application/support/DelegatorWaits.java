package com.bifos.assistant.orchestration.work.application.support;

import com.bifos.assistant.chat.artifact.application.port.WaitingDelegators;
import java.time.Clock;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * 맡긴 일의 결과를 지금 기다리는 실행을 적어 둔다. {@code DelegationWaiter} 가 기다리는 동안만 적으므로, 기다리지 않거나 기다릴 시간을 다 쓴 실행은 없다.
 *
 * <p>프로세스 메모리에 둔다. 서버가 다시 뜨면 기다리던 도구 호출도 함께 끊긴다. Hermes 는 Control Plane 도구를 하나씩 부르므로 실행 하나의 기다림은 하나다.
 */
@Component
@RequiredArgsConstructor
public class DelegatorWaits implements WaitingDelegators {

    private final Clock clock;
    private final Map<Long, Instant> waiting = new ConcurrentHashMap<>();


    /** {@code wait} 가 도는 동안 그 실행을 기다리는 것으로 적는다. */
    public <T> T during(Long executionId, Supplier<T> wait) {
        waiting.put(executionId, clock.instant());
        try {
            return wait.get();
        } finally {
            waiting.remove(executionId);
        }
    }


    @Override
    public Set<Long> waitingSince(Instant at) {
        return waiting.entrySet().stream()
            .filter(entry -> !entry.getValue().isAfter(at))
            .map(Map.Entry::getKey)
            .collect(Collectors.toUnmodifiableSet());
    }
}
