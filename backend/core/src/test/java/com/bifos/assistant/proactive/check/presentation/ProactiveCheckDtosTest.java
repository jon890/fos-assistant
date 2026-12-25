package com.bifos.assistant.proactive.check.presentation;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.proactive.check.application.dto.CheckBlocker;
import com.bifos.assistant.proactive.check.application.dto.CheckBlockerCode;
import com.bifos.assistant.proactive.check.application.dto.CheckReadiness;
import com.bifos.assistant.proactive.check.application.dto.CheckStatusView;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.type.CheckInvalidReason;
import com.bifos.assistant.proactive.check.domain.type.CheckSkippedReason;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.proactive.check.presentation.ProactiveCheckDtos.StatusResponse;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** 살펴보기 상태 응답이 내는 JSON 의 칸과 값을 고정한다. */
class ProactiveCheckDtosTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final Instant NOW = Instant.parse("2026-12-25T00:00:00Z");


    @Test
    @DisplayName("막는 까닭과 결과를 읽지 못한 마지막 살펴보기는 이름 그대로 나간다")
    void writesBlockersAndInvalidCheck() {
        ProactiveCheck check = started();
        check.succeedInvalid(CheckInvalidReason.NOT_JSON, 0, 0, NOW.plusSeconds(30));

        assertThat(json(check, List.of(
            new CheckBlocker(CheckBlockerCode.TOOLSETS_NOT_ALLOWED, List.of("terminal")),
            CheckBlocker.of(CheckBlockerCode.READINESS_UNKNOWN)))).isEqualTo("{\"available\":false,\"blockers\":["
                + "{\"code\":\"TOOLSETS_NOT_ALLOWED\",\"toolsets\":[\"terminal\"]},{\"code\":\"READINESS_UNKNOWN\",\"toolsets\":[]}],"
                + "\"lastCheck\":{\"status\":\"SUCCEEDED\",\"outcome\":\"INVALID_RESULT\",\"invalidReason\":\"NOT_JSON\",\"skippedReason\":null,"
                + "\"startedAt\":\"2026-12-25T00:00:00Z\",\"finishedAt\":\"2026-12-25T00:00:30Z\"}}");
    }


    @Test
    @DisplayName("도는 살펴보기의 빈 칸은 null 로, 모델을 부르지 않은 살펴보기는 까닭의 이름으로 나간다")
    void writesRunningAndSkippedCheck() {
        assertThat(json(started(), List.of())).isEqualTo("{\"available\":true,\"blockers\":[],"
            + "\"lastCheck\":{\"status\":\"RUNNING\",\"outcome\":null,\"invalidReason\":null,\"skippedReason\":null,"
            + "\"startedAt\":\"2026-12-25T00:00:00Z\",\"finishedAt\":null}}");

        for (CheckSkippedReason reason : CheckSkippedReason.values()) {
            ProactiveCheck skipped = started();
            skipped.skip(reason, NOW);
            assertThat(json(skipped, List.of())).contains("\"outcome\":null", "\"skippedReason\":\"" + reason.name() + "\"");
        }
    }


    private static ProactiveCheck started() {
        return ProactiveCheck.started(1L, 2L, 3L, CheckTrigger.MANUAL, false, NOW);
    }


    private static String json(ProactiveCheck check, List<CheckBlocker> blockers) {
        return JSON.writeValueAsString(StatusResponse.from(new CheckStatusView(new CheckReadiness(blockers), check)));
    }
}
