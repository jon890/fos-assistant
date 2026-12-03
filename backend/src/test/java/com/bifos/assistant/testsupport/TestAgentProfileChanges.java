package com.bifos.assistant.testsupport;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.agent.application.AgentProfileChanges;
import com.bifos.assistant.agent.domain.Agent;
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
}
