package com.bifos.assistant.proactive.check.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.proactive.check.domain.type.CheckInvalidReason;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** 지켜보기 결과 블록을 읽는 규칙이다. 모든 값은 합성이다. */
class WatchResultBlockTest {

    @Test
    @DisplayName("마지막 결과 블록의 상태, 새 소식, 알림 한 줄, 출처를 읽고 긴 알림은 80자에서 자른다")
    void readsLastBlock() {
        WatchResult result = WatchResultBlock.read(block("{\"state\":\"옛것\",\"notify\":false}")
            + block("```json\n{\"state\":\"표가\\n나왔다\",\"notify\":true,\"notice\":\"" + "가".repeat(90)
                + "\",\"source\":\"https://example.com/a\",\"halt\":null}\n```"))
            .result();

        assertThat(result.state()).isEqualTo("표가 나왔다");
        assertThat(result.news()).isTrue();
        assertThat(result.notice()).hasSize(80);
        assertThat(result.source()).isEqualTo("https://example.com/a");
        assertThat(result.halted()).isFalse();
    }


    @Test
    @DisplayName("새 소식인데 알림 한 줄이 없으면 상태 글로 채우고, 막힌 까닭이 있으면 막힘이다")
    void fillsNoticeAndHalt() {
        assertThat(WatchResultBlock.read(block("{\"state\":\"표가 나왔다\",\"notify\":true}")).result().notice()).isEqualTo("표가 나왔다");
        assertThat(WatchResultBlock.read(block("{\"state\":\"못 봄\",\"notify\":false,\"halt\":\"접근 차단\"}")).result().halted()).isTrue();
    }


    @ParameterizedTest
    @CsvSource({"javascript:alert(1)", "/schedule", "ftp://example.com/a", "https:///a", "file:///etc/passwd"})
    @DisplayName("http 나 https 절대 주소가 아닌 출처는 버린다")
    void dropsUnsafeSource(String source) {
        assertThat(WatchResultBlock.read(block("{\"state\":\"가\",\"notify\":false,\"source\":\"" + source + "\"}")).result().source()).isNull();
    }


    @Test
    @DisplayName("빈 답, 블록 없음, 깨진 JSON, 상태나 알림 여부가 없는 값은 읽지 못한 까닭을 준다")
    void reportsInvalid() {
        assertThat(WatchResultBlock.read(" ").invalid()).isEqualTo(CheckInvalidReason.EMPTY_ANSWER);
        assertThat(WatchResultBlock.read("표가 없다").invalid()).isEqualTo(CheckInvalidReason.NO_BLOCK);
        assertThat(WatchResultBlock.read(block("{")).invalid()).isEqualTo(CheckInvalidReason.NOT_JSON);
        assertThat(WatchResultBlock.read(block("{\"notify\":true}")).invalid()).isEqualTo(CheckInvalidReason.BAD_OUTCOME);
        assertThat(WatchResultBlock.read(block("{\"state\":\"가\",\"notify\":\"true\"}")).invalid()).isEqualTo(CheckInvalidReason.BAD_OUTCOME);
    }


    private static String block(String json) {
        return "글\n<watch-result>\n" + json + "\n</watch-result>\n";
    }
}
