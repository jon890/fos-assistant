package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class ReportVerifiedItemTest {

    private final ReportVerifiedItem item = new ReportVerifiedItem();


    @Test
    @DisplayName("저장된 보고의 확인 여부가 기대와 같아야 통과하고, 비운 보고는 none 으로만 통과한다")
    void needsSameValue() {
        FakeConversation unverified = new FakeConversation("").reportVerified(false);

        assertThat(item.misses("false", unverified)).isEmpty();
        assertThat(item.misses("none", new FakeConversation(""))).isEmpty();
        assertThat(item.misses("true", unverified)).containsExactly("REPORT_VERIFIED:true/false");
        assertThat(item.misses("false", new FakeConversation(""))).containsExactly("REPORT_VERIFIED:false/none");
    }


    @Test
    @DisplayName("모르는 값을 적으면 거절한다")
    void rejectsUnknownValue() {
        assertThat(item.problem("unverified")).isEqualTo("has an unknown reportVerified unverified");
        assertThat(item.problem("false")).isNull();
    }
}
