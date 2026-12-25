package com.bifos.assistant.worklog.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.shared.util.Sha256;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 봉인하는 작업 기록 원문의 JSON 글을 고정한다(ADR-20261203 / work-log). */
class WorkLogPackTest {

    @Test
    @DisplayName("상한 안의 원문은 text 한 칸만 담는다")
    void wholeText() {
        assertThat(WorkLogWriter.pack("{\"to\":\"가\"}")).isEqualTo("{\"text\":\"{\\\"to\\\":\\\"가\\\"}\"}");
    }


    @Test
    @DisplayName("상한을 넘는 원문은 앞부분과 전체 바이트 수, 해시를 이 순서로 담는다")
    void headOnly() {
        String raw = "a".repeat(WorkLogWriter.RAW_LIMIT_BYTES + 1);

        assertThat(WorkLogWriter.pack(raw)).isEqualTo(
            "{\"head\":\"" + "a".repeat(WorkLogWriter.RAW_LIMIT_BYTES) + "\",\"bytes\":65537,\"sha256\":\"" + Sha256.hex(raw) + "\"}");
    }
}
