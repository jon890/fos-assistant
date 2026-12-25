package com.bifos.assistant.proactive.check.domain;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import com.bifos.assistant.testsupport.LogCapture;
import java.time.Instant;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.test.util.ReflectionTestUtils;

class CheckReportJsonConverterTest {

    @Test
    @DisplayName("셸 호출 수와 알린 사실이 없던 옛 보고를 읽으면 0과 빈 값으로 채우고 나머지를 보존한다")
    void readsLegacyReport() {
        CheckReport report = CheckReportJsonConverter.read("""
            {"changed":["새 소식"],"done":[],"evidence":[],"needsApproval":[],"next":[],
             "announced":[{"topicKey":"topic:a","sourceUrl":"https://example.com/a","title":"새 소식"}],
             "acceptedProblemKeys":["problem:a"]}
            """);

        assertThat(report.shellCalls()).isZero();
        assertThat(report.executionId()).isNull();
        assertThat(report.changed()).containsExactly("새 소식");
        assertThat(report.announced()).containsExactly(new ReportedFinding("topic:a", "https://example.com/a", "새 소식", List.of(), false));
        assertThat(report.acceptedProblemKeys()).containsExactly("problem:a");
    }


    @Test
    @DisplayName("사실 하나만 적은 옛 보고는 그 사실 한 칸으로, 비워 둔 옛 보고는 빈 목록으로 읽는다")
    void readsLegacySingleFact() {
        CheckReport report = CheckReportJsonConverter.read("""
            {"changed":[],"done":[],"evidence":[],"needsApproval":[],"next":[],
             "announced":[{"topicKey":"topic:a","title":"새 소식","fact":"마감 12월 31일"},{"topicKey":"topic:b","title":"다른 소식","fact":null}]}
            """);

        assertThat(report.announced()).containsExactly(
            new ReportedFinding("topic:a", null, "새 소식", List.of("마감 12월 31일"), false),
            new ReportedFinding("topic:b", null, "다른 소식", List.of(), false));
    }


    @Test
    @DisplayName("알린 사실 모두와 잘렸다는 표시를 저장하고 그대로 다시 읽는다")
    void preservesAllFacts() {
        CheckReport report = new CheckReport(List.of(), List.of(), List.of(), List.of(), List.of(),
            List.of(new ReportedFinding("topic:a", "https://example.com/a", "새 소식", List.of("마감 12월 31일", "만 19세 이상"), true)),
            List.of());

        assertThat(CheckReportJsonConverter.read(CheckReportJsonConverter.write(report))).isEqualTo(report);
    }


    @Test
    @DisplayName("셸 호출 수와 실행 번호가 저장된 보고를 다시 읽으면 기존 값이 유지된다")
    void preservesStoredReport() {
        CheckReport report = new CheckReport(List.of("소식"), List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), 5, 12L);

        assertThat(CheckReportJsonConverter.read(CheckReportJsonConverter.write(report))).isEqualTo(report);
    }


    @Test
    @DisplayName("형식이 맞지 않는 보고는 경고와 함께 건너뛰고 열람 시각을 갱신해도 원본을 보존한다")
    void skipsUnreadableReportAndKeepsRawJson() {
        Instant now = Instant.parse("2026-12-20T00:00:00Z");
        ProactiveCheck check = ProactiveCheck.started(1L, 2L, 3L, CheckTrigger.EVENT, false, now);
        String raw = "{\"announced\":123}";
        ReflectionTestUtils.setField(check, "id", 42L);
        ReflectionTestUtils.setField(check, "report", raw);

        try (LogCapture logs = LogCapture.of(ProactiveCheck.class)) {
            assertThat(check.report()).isNull();
            assertThat(logs.messages(Level.WARN)).singleElement()
                .satisfies(message -> assertThat(message).contains("살펴보기 보고를 읽지 못했다 checkId=42").doesNotContain(raw));
        }
        check.openReport(now);

        assertThat(ReflectionTestUtils.getField(check, "report")).isEqualTo(raw);
        assertThat(check.reportOpenedAt()).isEqualTo(now);
    }
}
