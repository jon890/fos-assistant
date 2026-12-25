package com.bifos.assistant.proactive.check.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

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
}
