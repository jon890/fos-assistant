package com.bifos.assistant.hermes;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.hermes.application.dto.ConnectorScheduledTask;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

class ConnectorScheduledTaskTest {
    private static final JsonMapper JSON = JsonMapper.builder().build();


    @Test
    @DisplayName("카탈로그의 scheduled_tasks 를 선언 순서대로 읽고 필수 칸이 빈 항목만 뺀다")
    void readsDeclaredTasksAndDropsBrokenOnes() {
        String declared = "["
            + "{\"id\":\"month-end-review\",\"title\":\"말일 지출 리뷰\",\"instruction\":\"리뷰한다\",\"cron\":\"0 20 L * *\",\"skill\":\"book\"},"
            + "{\"id\":\"broken\",\"title\":\"\",\"instruction\":\"글\",\"cron\":\"0 9 * * *\",\"skill\":\"book\"},"
            + "{\"id\":\"no-skill\",\"title\":\"제목\",\"instruction\":\"글\",\"cron\":\"0 9 * * *\"},"
            + "\"글\","
            + "{\"id\":\"second\",\"title\":\"둘째\",\"instruction\":\"둘째 일\",\"cron\":\"0 9 * * 1\",\"skill\":\"book\"}]";

        assertThat(ConnectorScheduledTask.read(JSON.readTree(declared))).containsExactly(
            new ConnectorScheduledTask("month-end-review", "말일 지출 리뷰", "리뷰한다", "0 20 L * *", "book"),
            new ConnectorScheduledTask("second", "둘째", "둘째 일", "0 9 * * 1", "book"));
    }


    @Test
    @DisplayName("칸이 없거나 배열이 아니면 빈 목록이다. 옛 대시보드 plugin 의 카탈로그도 그대로 읽힌다")
    void missingOrNonArrayIsEmpty() {
        assertThat(ConnectorScheduledTask.read(null)).isEmpty();
        assertThat(ConnectorScheduledTask.read(JSON.readTree("{}"))).isEmpty();
        assertThat(ConnectorScheduledTask.read(JSON.readTree("null"))).isEmpty();
    }
}
