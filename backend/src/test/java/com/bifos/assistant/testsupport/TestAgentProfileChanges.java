package com.bifos.assistant.testsupport;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentProfileChanges;
import com.bifos.assistant.agent.domain.Agent;
import java.util.function.Function;
import java.util.function.Supplier;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 사본 전환을 다루지 않는 관리자 단위 검사에서 기존 행 수정만 실행한다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class TestAgentProfileChanges {

    public static AgentProfileChanges passthrough() {
        AgentProfileChanges changes = mock(AgentProfileChanges.class);
        when(changes.update(anyString(), any(), any())).thenAnswer(invocation -> {
            Supplier<Agent> update = invocation.getArgument(2);
            return update.get();
        });
        return changes;
    }


    /** 에이전트 잠금 안의 다시 읽기를 {@code current} 로 돌려주는 대역이다. 실행 시작을 다루는 단위 검사가 쓴다. */
    public static AgentProfileChanges lockedOn(Agent current) {
        AgentProfileChanges changes = mock(AgentProfileChanges.class);
        when(changes.locked(any(), any())).thenAnswer(invocation -> {
            Function<Agent, Object> change = invocation.getArgument(1);
            return change.apply(current);
        });
        return changes;
    }
}
