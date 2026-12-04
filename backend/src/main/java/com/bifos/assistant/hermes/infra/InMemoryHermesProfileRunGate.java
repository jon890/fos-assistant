package com.bifos.assistant.hermes.infra;

import com.bifos.assistant.hermes.application.port.HermesProfileRunGate;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import org.springframework.stereotype.Component;

/** {@link HermesProfileRunGate} 의 메모리 구현이다. {@link HermesAgentRuntime} 이 실행을 보내기 전에 {@link #requireOpen} 을 부른다. */
@Component
public class InMemoryHermesProfileRunGate implements HermesProfileRunGate {

    private final ConcurrentMap<String, Integer> closed = new ConcurrentHashMap<>();


    @Override
    public void close(String profileName) {
        closed.merge(profileName, 1, Integer::sum);
    }


    @Override
    public void open(String profileName) {
        closed.computeIfPresent(profileName, (name, count) -> count > 1 ? count - 1 : null);
    }


    /** 막힌 profile 이면 {@code AGENT_BUSY} 로 거절한다. */
    void requireOpen(String profileName) {
        if (closed.containsKey(profileName)) {
            throw new ApiException(ErrorCode.AGENT_BUSY, "the agent owner is being changed");
        }
    }
}
