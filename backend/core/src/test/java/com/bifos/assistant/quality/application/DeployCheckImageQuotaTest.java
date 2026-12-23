package com.bifos.assistant.quality.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.bifos.assistant.quality.application.dto.ToolObservation;
import com.bifos.assistant.usage.execution.domain.ExecutionEvent;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 그림 도구의 실패 요약에서 서비스 한도를 구분하는지 본다. */
class DeployCheckImageQuotaTest {

    @ParameterizedTest(name = "{0} / {1}")
    @CsvSource(delimiter = '|', nullValues = "NULL", textBlock = """
        image_generate | Codex images API returned HTTP 429: usage limit reached | QUOTA_EXHAUSTED
        image_generate | Codex images API returned HTTP 500: server error        | NULL
        image_generate | NULL                                                    | NULL
        web_search     | HTTP 429                                                | NULL
        """)
    @DisplayName("한도 상태는 그림 도구가 429 로 실패했을 때만 붙고, 실패 글은 관찰 값에 남지 않는다")
    void marksOnlyImageQuota(String tool, String summary, String status) {
        ExecutionEvent event = mock(ExecutionEvent.class);
        when(event.toolName()).thenReturn(tool);
        when(event.failed()).thenReturn(true);
        when(event.errorSummary()).thenReturn(summary);

        assertThat(DeployCheckObserver.observedTool(event)).isEqualTo(new ToolObservation(tool, true, status));
    }
}
