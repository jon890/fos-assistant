package com.bifos.assistant.orchestration.subtask.infra;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.bifos.assistant.crypto.domain.TextCipher;
import com.bifos.assistant.orchestration.delegation.domain.DelegationGuidance;
import com.bifos.assistant.orchestration.subtask.domain.DelegatedSubtask;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SubtaskGuidanceTextsTest {

    @Test
    @DisplayName("암호화를 설정하지 않은 설치에서는 기존 본문과 같은 경계를 쓰고 안내는 원래 지시와 별도로 유지한다")
    void unencryptedInstallationKeepsSeparateGuidance() {
        TextCipher cipher = mock(TextCipher.class);
        when(cipher.enabled()).thenReturn(false);
        SubtaskTexts texts = new SubtaskTexts(cipher);
        DelegatedSubtask row = row().withGuidance(new DelegationGuidance("합성 안내"));
        texts.seal(row);
        assertThat(row.textKeyId()).isNull();
        assertThat(texts.task(row)).isEqualTo("합성 지시");
        assertThat(texts.guidance(row)).isEqualTo(new DelegationGuidance("합성 안내"));
        assertThat(row.delegationGuidanceText()).isEqualTo("합성 안내");
        verify(cipher).enabled();
        verifyNoMoreInteractions(cipher);
    }


    @Test
    @DisplayName("옛 줄의 안내 null 은 암호화 설정을 보지 않고 비어 있다")
    void legacyRowHasNoGuidance() {
        TextCipher cipher = mock(TextCipher.class);
        assertThat(new SubtaskTexts(cipher).guidance(row())).isNull();
        verifyNoInteractions(cipher);
    }


    private static DelegatedSubtask row() {
        return DelegatedSubtask.waiting(1L, 0, "synthetic", 2L, 3L, 4L, null, 5L, "합성 이름", "합성 지시", List.of(), "synthetic-session", null,
            Instant.EPOCH);
    }
}
