package com.bifos.assistant.hermes.infra.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.runtime.domain.TokenUsage;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/**
 * Hermes v0.21.0 의 실제 실행 상태 응답 형식을 검증한다.
 *
 * <p>2026-09-17 에 운영 환경에서 확인했다. 응답에는 공급자와 캐시 토큰 수가 없다.
 * {@code model} 은 API 서버의 모델 이름이며, 기본값은 profile 이름이다.
 */
class RealHermesResponseShapeTest {

    private static final String RUN_STATUS = """
            {
              "object": "hermes.run",
              "run_id": "run_8b4418b4886843f08408f924621ec005",
              "status": "completed",
              "session_id": "run_8b4418b4886843f08408f924621ec005",
              "model": "bifos",
              "last_event": "run.completed",
              "output": "안녕하세요, 무엇을 도와드릴까요?",
              "usage": {"input_tokens": 561, "output_tokens": 15, "total_tokens": 576}
            }
            """;

    private final JsonMapper mapper = JsonMapper.builder().build();


    @Test
    @DisplayName("reads the token counts a real run reports")
    void readsTheTokenCountsARealRunReports() {
        TokenUsage usage = HttpHermesRunsClient.readUsage(mapper.readTree(RUN_STATUS).path("usage"));

        assertThat(usage.inputTokens()).isEqualTo(561);
        assertThat(usage.outputTokens()).isEqualTo(15);
        assertThat(usage.totalTokens()).isEqualTo(576);
        assertThat(usage.cachedInputTokens()).isNull();
    }


    @Test
    @DisplayName("the run reports the profile name where a model would go")
    void theRunReportsTheProfileNameWhereAModelWouldGo() {
        assertThat(mapper.readTree(RUN_STATUS).get("model").asString()).isEqualTo("bifos");
        assertThat(mapper.readTree(RUN_STATUS).get("provider")).isNull();
    }
}
