package com.bifos.assistant.connector.connection.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.agent.domain.AgentIntroduction;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class SpecialistIntroductionsTest {

    @Test
    @DisplayName("긴 플러그인 설명에서도 서로 다른 업무를 소개 상한 안에 담는다")
    void summarizesMultipleResponsibilities() {
        String description = "문서 작성과 편집을 맡아요. 기록 검색과 회의 정리를 맡아요, 여러 대화의 기록과 파일을 사용자와 함께 정리해요. "
            + "정리한 결과물을 요청한 형식과 날짜에 따라 사용자에게 전달해요.";

        assertThat(SpecialistIntroductions.description("문서", description))
            .contains("문서 작성과 편집", "기록 검색과 회의 정리")
            .hasSizeLessThanOrEqualTo(AgentIntroduction.MAX_DESCRIPTION_CHARS);
    }


    @Test
    @DisplayName("설명이 비었으면 기존 서비스 소개를 쓰고 상한을 넘으면 소개를 비운다")
    void fallsBackWhenDescriptionIsMissing() {
        assertThat(SpecialistIntroductions.description("메모", " ")).isEqualTo("메모 일을 맡아요");
        assertThat(SpecialistIntroductions.description("가".repeat(AgentIntroduction.MAX_DESCRIPTION_CHARS), "")).isNull();
    }
}
