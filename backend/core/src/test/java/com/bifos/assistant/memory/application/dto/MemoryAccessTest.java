package com.bifos.assistant.memory.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 실행이 습관 문서의 key 를 받는지의 판정이다. */
class MemoryAccessTest {

    private static final String HABIT = "next-step-purchase";


    @Test
    @DisplayName("사람이 시작한 실행과 사용자 화면은 습관 문서를 받고, 사람이 시작하지 않은 실행과 하루 정리는 받지 않는다")
    void habitKeyFollowsOrigin() {
        MemoryAccess agent = MemoryAccess.of(Set.of("core"));

        assertThat(agent.startedBy(false).allowsKey(HABIT)).isTrue();
        assertThat(MemoryAccess.owner().allowsKey(HABIT)).isTrue();
        assertThat(agent.startedBy(true).allowsKey(HABIT)).isFalse();
        assertThat(MemoryAccess.organize(Set.of("core")).allowsKey(HABIT)).isFalse();
        assertThat(MemoryAccess.organize(Set.of("core")).startedBy(false).allowsKey(HABIT)).as("하루 정리는 다시 열리지 않는다").isFalse();
    }


    @Test
    @DisplayName("사람이 시작하지 않은 실행도 다른 문서와 받는 영역은 그대로다")
    void otherDocumentsStay() {
        MemoryAccess unattended = MemoryAccess.of(Set.of("core")).startedBy(true);

        assertThat(unattended.allowsKey("moving")).isTrue();
        assertThat(unattended.allowsKey(null)).isTrue();
        assertThat(unattended.allows("core")).isTrue();
        assertThat(unattended.allows("health")).isFalse();
        assertThat(unattended.personalOnly()).isFalse();
    }


    @Test
    @DisplayName("묶음은 사람이 시작한 실행, 사용자 화면, 하루 정리가 받고 사람이 시작하지 않은 실행은 받지 않는다")
    void linkedRecordKeyFollowsRun() {
        String linked = "linked-record-movie";
        MemoryAccess agent = MemoryAccess.of(Set.of("core"));

        assertThat(agent.startedBy(false).allowsKey(linked)).isTrue();
        assertThat(MemoryAccess.owner().allowsKey(linked)).isTrue();
        assertThat(MemoryAccess.organize(Set.of("core")).allowsKey(linked)).isTrue();
        assertThat(agent.startedBy(true).allowsKey(linked)).isFalse();
    }
}
