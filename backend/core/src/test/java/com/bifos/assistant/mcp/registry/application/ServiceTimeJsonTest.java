package com.bifos.assistant.mcp.registry.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.shared.config.ServiceTimeProperties;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ServiceTimeJsonTest {
    private final ServiceTimeJson json = new ServiceTimeJson(JsonMapper.builder().build(), new ServiceTimeProperties("Asia/Seoul"));


    @Test
    @DisplayName("모델에게 주는 조회의 시각은 글로 쓸 때도 나무로 바꿀 때도 서비스 시간대로 적고 빈 시각은 그대로 둔다")
    void writesInstantInServiceTime() {
        View view = new View(Instant.parse("2026-12-13T13:40:00Z"), null);

        assertThat(json.write(view)).contains("2026-12-13T22:40+09:00", "\"checkedAt\":null").doesNotContain("13:40");
        assertThat(json.tree(view).path("expiresAt").asString()).isEqualTo("2026-12-13T22:40+09:00");
    }


    private record View(Instant expiresAt, Instant checkedAt) {
    }
}
