package com.bifos.assistant.connector.connection.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 독립 기능 에이전트를 저절로 만들 때의 소개를 본다. */
class SpecialistIntroductionsTest {

    @Test
    @DisplayName("새 에이전트의 소개는 서비스 이름을 담고, 상한을 넘는 소개는 비운다")
    void introductionNamesServiceWithinLimit() {
        assertThat(SpecialistIntroductions.introduction("커리어 담당", "커리어").description()).contains("커리어");
        assertThat(SpecialistIntroductions.introduction("긴 이름 담당", "가".repeat(60)).description()).isNull();
    }
}
