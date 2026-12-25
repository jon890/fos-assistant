package com.bifos.assistant.proactive.check.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.proactive.check.application.dto.CheckResultBlock.Finding;
import com.bifos.assistant.proactive.check.application.dto.JudgedFinding;
import com.bifos.assistant.proactive.check.domain.type.FindingKind;
import com.bifos.assistant.proactive.check.domain.type.FindingReason;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 모델이 고른 발견을 안전 경계 밖의 까닭으로 내리지 않는 것과, 거짓 링크와 사건 묶음의 경계를 고정한다. */
class FindingJudgementTest {

    private static final String URL = "https://example.com/kafka";
    private static final String TOPIC = "study:kafka-exactly-once";


    private static Finding finding(String topicKey, String sourceUrl, String checkedAt) {
        return new Finding(
            "study", topicKey, "Kafka 정확히 한 번 처리", sourceUrl, checkedAt, null, null, List.of(), false, List.of(), List.of(), null, null);
    }


    @Test
    @DisplayName("확인 시각이 오래됐거나 읽을 수 없거나 없고, 이유와 사실과 다음 행동이 비어도 모델이 고른 발견은 새로 알릴 것이다")
    void keepsWhatTheModelChose() {
        for (String checkedAt : new String[] {"2020-01-01T00:00:00Z", "어제 오후", null}) {
            JudgedFinding judged = FindingJudgement.judge(finding(TOPIC, URL, checkedAt));

            assertThat(judged.kind()).as("checkedAt=%s", checkedAt).isEqualTo(FindingKind.NEW);
            assertThat(judged.reason()).isNull();
            assertThat(judged.sourceUrl()).isEqualTo(URL);
        }
    }


    @Test
    @DisplayName("주소가 없거나 http 나 https 의 절대 주소가 아니면 참고로 내리고 주소를 남기지 않는다")
    void unsafeOrRelativeSourceUrlIsNoSource() {
        for (String url : new String[] {
            null,
            " ",
            "javascript:alert(1)",
            "ftp://example.com/a",
            "/relative/path",
            "example.com/a",
            "https://",
            "https:///a",
            "http://a b"
        }) {
            JudgedFinding judged = FindingJudgement.judge(finding(TOPIC, url, null));

            assertThat(judged.kind()).as("url=%s", url).isEqualTo(FindingKind.REFERENCE);
            assertThat(judged.reason()).isEqualTo(FindingReason.NO_SOURCE);
            assertThat(judged.sourceUrl()).isNull();
        }
    }


    @Test
    @DisplayName("사건 실행은 주제 키가 입력의 새 항목이 아니거나 비어 있는 발견을 참고로 내리고, 새 항목의 발견은 그대로 둔다")
    void withinEventKeepsOnlyInputItems() {
        Set<String> eventIds = Set.of("a1");

        assertThat(FindingJudgement.withinEvent(FindingJudgement.judge(finding("a1", URL, null)), eventIds).kind())
            .isEqualTo(FindingKind.NEW);
        for (String topicKey : new String[] {"b2", null}) {
            JudgedFinding judged = FindingJudgement.withinEvent(FindingJudgement.judge(finding(topicKey, URL, null)), eventIds);

            assertThat(judged.kind()).as("topicKey=%s", topicKey).isEqualTo(FindingKind.REFERENCE);
            assertThat(judged.reason()).isEqualTo(FindingReason.NOT_IN_EVENT);
        }
    }
}
