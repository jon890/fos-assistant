package com.bifos.assistant.usage.execution.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;
import java.util.function.Function;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

/** 실행이 사람이 시작하지 않은 일에서 나왔는지의 판정이다. 적어 둔 값이 없는 옛 실행을 함께 본다. */
class AgentExecutionOriginTest {

    private static final Long ROOT = 77L;
    private static final Function<Long, Optional<AgentExecution>> NO_ROW = id -> Optional.empty();


    @Test
    @DisplayName("적어 둔 값이 있으면 무인 표시나 루트와 달라도 그 값을 쓴다")
    void storedValueWins() {
        assertThat(execution(null, true, false).startedFromUnattendedWork(NO_ROW)).isFalse();
        assertThat(execution(ROOT, false, true).startedFromUnattendedWork(id -> Optional.of(execution(null, false, false)))).isTrue();
    }


    @Test
    @DisplayName("값이 빈 옛 루트 실행은 무인 표시로 정한다")
    void oldRootFollowsUnattendedMark() {
        assertThat(execution(null, true, null).startedFromUnattendedWork(NO_ROW)).isTrue();
        assertThat(execution(null, false, null).startedFromUnattendedWork(NO_ROW)).isFalse();
    }


    @Test
    @DisplayName("값이 빈 옛 하위 실행은 트리 루트의 값과 무인 표시로 정하고, 루트 줄이 없으면 사람이 시작하지 않았다고 본다")
    void oldChildFollowsRoot() {
        AgentExecution child = execution(ROOT, false, null);

        assertThat(child.startedFromUnattendedWork(id -> Optional.of(execution(null, true, null)))).isTrue();
        assertThat(child.startedFromUnattendedWork(id -> Optional.of(execution(null, false, true)))).isTrue();
        assertThat(child.startedFromUnattendedWork(id -> Optional.of(execution(null, false, null)))).isFalse();
        assertThat(child.startedFromUnattendedWork(NO_ROW)).isTrue();
    }


    private static AgentExecution execution(Long rootId, boolean unattended, Boolean stored) {
        AgentExecution execution = AgentExecution.builder().rootExecutionId(rootId).fromUnattendedWork(stored).build();
        // 무인 표시는 저장소 쿼리로만 적어 엔티티에 넣는 길이 없다
        ReflectionTestUtils.setField(execution, "unattended", unattended);
        return execution;
    }
}
