package com.bifos.assistant.proactive;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.task.domain.TaskRun;
import com.bifos.assistant.task.domain.type.TaskRunReason;
import com.bifos.assistant.task.domain.type.TaskRunStatus;
import com.bifos.assistant.testsupport.BackendIntegrationTest;
import com.bifos.assistant.testsupport.LongProactiveCheckTimeouts;
import com.bifos.assistant.testsupport.OverrideProperties;
import java.time.Instant;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 멈춘 일을 짚는 설정을 끄면 브리핑이 멈춘 일을 넣지 않고, 연결이 없는 사람은 지금처럼 건너뛴다(resume-yesterday 설계 「연결이 없는 사람의 브리핑」).
 */
@BackendIntegrationTest
@LongProactiveCheckTimeouts
@OverrideProperties("assistant.task.briefing-resume.enabled=false")
class BriefingResumeOffTest extends BriefingResumeTestSupport {

    private static final Instant YESTERDAY = Instant.parse("2026-11-02T06:00:00Z");


    @Test
    @DisplayName("연결이 있는 사람의 입력에 멈춘 일이 없다")
    void connectedInputHasNoStops() throws InterruptedException {
        loginStop("두유 주문해 줘", YESTERDAY);
        answerWith("좋은 아침이에요.");

        fire(SEVEN);

        assertThat(stub().received().getLast().input()).doesNotContain("멈춘 일", "두유 주문해 줘");
    }


    @Test
    @DisplayName("연결이 없는 사람은 멈춘 일이 있어도 Hermes 를 부르지 않고 NO_CONNECTIONS 로 건너뛴다")
    void unconnectedSkips() throws InterruptedException {
        jdbc.update("DELETE FROM agent_connector_binding WHERE agent_id = ?", agent.id());
        askStop("장 볼 곳 골라 줘", YESTERDAY);

        TaskRun finished = fire(SEVEN);

        assertThat(finished.status()).isEqualTo(TaskRunStatus.SKIPPED);
        assertThat(finished.reason()).isEqualTo(TaskRunReason.NO_CONNECTIONS);
        assertThat(stub().received()).isEmpty();
    }
}
