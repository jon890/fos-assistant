package com.bifos.assistant.usage.subagent.domain.type;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.usage.responsetime.domain.type.ResponseScope;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 사용량 표에 저장되는 글자를 고정한다. 이름을 바꾸거나 빼려면 저장된 줄을 함께 옮겨야 한다. */
class SubagentStoredNamesTest {

    @Test
    @DisplayName("하위 에이전트 사용량의 상태와 미확인 까닭은 글자 상수로 적던 때와 같은 이름으로 저장된다")
    void keepsStoredNames() {
        assertThat(SubagentUsageStatus.values()).extracting(Enum::name).containsExactly("WAITING", "DONE", "EXPIRED");
        assertThat(SubagentUnconfirmedReason.values()).extracting(Enum::name)
            .containsExactly("DEADLINE", "AGENT_MISSING", "PROFILE_CHANGED", "PRICE_UNKNOWN", "PROVIDER_UNKNOWN", "USAGE_UNKNOWN");
        assertThat(ResponseScope.values()).extracting(Enum::name).containsExactly("CHAT", "EVAL");
    }
}
