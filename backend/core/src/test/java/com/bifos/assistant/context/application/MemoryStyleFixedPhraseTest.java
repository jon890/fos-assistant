package com.bifos.assistant.context.application;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.instruction.application.InstructionTestSupport;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 글 문체를 남길 때 매번 똑같이 쓰는 문구를 원문 그대로 적으라는 기준이 기억 절과 개인 지식 절에 있는지 본다.
 *
 * <p>문체를 "인사로 시작한다" 처럼 뭉뚱그려 남겨 새 대화의 초안에서 별명이 빠진 실패가 있었다(품질 묶음 {@code memory-capture-rules} 의
 * {@code blog-style-by-card}, 2026-12-11). 모델이 실제로 그렇게 남기는지는 그 문항이 본다.
 */
class MemoryStyleFixedPhraseTest {

    @Test
    @DisplayName("기억 절은 글 문체를 남길 때 자기소개 인사, 별명, 맺음말을 원문 그대로 적되 그 안의 비밀값은 빼라고 말한다")
    void memorySectionKeepsFixedPhrasesVerbatim() {
        assertThat(InstructionTestSupport.sets().current().body(InstructionCatalog.MEMORY))
            .contains("매번 똑같이 쓰는 문구(자기소개 인사, 스스로 부르는 별명, 맺음말)를 원문 그대로 적되, 그 안의 비밀값(계좌번호, 카드 번호 등)은 빼고 적는다");
    }


    @Test
    @DisplayName("개인 지식 절은 지식 문서에도 글 문체의 고정 문구 기준이 같다고 말한다")
    void knowledgeSectionSharesFixedPhraseRule() {
        assertThat(InstructionTestSupport.sets().current().body(InstructionCatalog.PERSONAL_KNOWLEDGE)).contains("글 문체의 고정 문구를 원문 그대로 적는 기준도 같다");
    }
}
