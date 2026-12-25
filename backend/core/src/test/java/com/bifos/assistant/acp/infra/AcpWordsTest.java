package com.bifos.assistant.acp.infra;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** ACP 런타임이 보내는 글자를 한 곳에서 읽는 규칙을 고정한다. */
class AcpWordsTest {

    @Test
    @DisplayName("아는 글자는 그 종류로 읽는다")
    void readsKnownWords() {
        assertThat(AcpUpdateKind.of("agent_message_chunk")).isEqualTo(AcpUpdateKind.MESSAGE_CHUNK);
        assertThat(AcpUpdateKind.of("tool_call")).isEqualTo(AcpUpdateKind.TOOL_CALL);
        assertThat(AcpUpdateKind.of("tool_call_update")).isEqualTo(AcpUpdateKind.TOOL_CALL_UPDATE);
        assertThat(AcpStopReason.of("end_turn")).isEqualTo(AcpStopReason.END_TURN);
        assertThat(AcpStopReason.of("cancelled")).isEqualTo(AcpStopReason.CANCELLED);
        assertThat(AcpToolStatus.of("completed")).isEqualTo(AcpToolStatus.COMPLETED);
        assertThat(AcpToolStatus.of("failed")).isEqualTo(AcpToolStatus.FAILED);
        assertThat(AcpPermissionKind.of("reject_once")).isEqualTo(AcpPermissionKind.REJECT_ONCE);
        assertThat(AcpPermissionKind.of("reject_always")).isEqualTo(AcpPermissionKind.REJECT_ALWAYS);
    }


    @Test
    @DisplayName("모르는 글자와 빈 글자는 예외 없이 그 밖으로 읽는다")
    void readsUnknownWordsAsOther() {
        for (String word : new String[] {"", "plan", "allow_once", "in_progress", "max_tokens"}) {
            assertThat(AcpUpdateKind.of(word)).isEqualTo(AcpUpdateKind.OTHER);
            assertThat(AcpStopReason.of(word)).isEqualTo(AcpStopReason.OTHER);
            assertThat(AcpToolStatus.of(word)).isEqualTo(AcpToolStatus.OTHER);
            assertThat(AcpPermissionKind.of(word)).isEqualTo(AcpPermissionKind.OTHER);
        }
    }
}
