package com.bifos.assistant.proactive.check.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class CheckReportJsonConverterTest {

    @Test
    @DisplayName("알린 사실 모두와 잘렸다는 표시를 저장하고 그대로 다시 읽는다")
    void preservesAllFacts() {
        CheckReport report = new CheckReport(List.of(), List.of(), List.of(), List.of(), List.of(),
            List.of(new ReportedFinding("topic:a", "https://example.com/a", "새 소식", List.of("마감 12월 31일", "만 19세 이상"), true)),
            List.of(), CheckNews.EMPTY);

        assertThat(CheckReportJsonConverter.read(CheckReportJsonConverter.write(report))).isEqualTo(report);
    }
}
