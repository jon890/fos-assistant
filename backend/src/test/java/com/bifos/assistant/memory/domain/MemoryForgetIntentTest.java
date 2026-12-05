package com.bifos.assistant.memory.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** 질문 원문의 기억을 지우라는 말을 확인한다(docs/features/memory/memory-capture-rules/spec.md 의 REQ6). */
class MemoryForgetIntentTest {

    @ParameterizedTest(name = "「{0}」 는 지우라는 말이다")
    @DisplayName("기억을 지우라는 말을 받는다")
    @ValueSource(strings = {
        "매운 음식 못 먹는다는 거 기억에서 지워",
        "그 기억 지워 줘",
        "그거 기억에서 삭제해 줘",
        "기억에서 빼 줘",
        "회사 얘기는 잊어 줘",
        "그건 잊어버려",
        "방금 말한 거 잊어",
        "고마워. 그리고 생일 기억은 지워 줘",
        "기억에서 ｓ 빼줘",
        "그 기억 삭제해",
        "기억에서 지워 주세요",
        "그건 잊어버려 줘",
        "기억에서 빼요",
    })
    void asks(String question) {
        assertThat(MemoryForgetIntent.present(question)).isTrue();
    }


    @ParameterizedTest(name = "「{0}」 는 지우라는 말이 아니다")
    @DisplayName("지우지 말라는 말과 기억 밖의 지우기는 받지 않는다")
    @ValueSource(strings = {
        "그 기억은 지우지 마",
        "기억에서 삭제하지 말아 줘",
        "잊어버리지 마",
        "기억 지우면 안 돼",
        "해산물 빼고 메뉴 추천해 줘",
        "파일 지워 줘",
        "이 메일 삭제해",
        "생일 기억해 줘",
        "어제 약속 잊어버렸어",
        "잊어서 미안해",
        "기억해 달라던 거 빼먹었어",
        "기억이 지워졌어",
        "그 기억 삭제했어",
        "",
        "   ",
    })
    void doesNotAsk(String question) {
        assertThat(MemoryForgetIntent.present(question)).isFalse();
    }


    @Test
    @DisplayName("질문이 없으면 지우라는 말이 아니다")
    void nullQuestion() {
        assertThat(MemoryForgetIntent.present(null)).isFalse();
    }


    @Test
    @DisplayName("기억과 지우라는 동사가 다른 문장에 있으면 받지 않는다")
    void separateSentences() {
        assertThat(MemoryForgetIntent.present("생일 기억해 줘. 그리고 메일은 지워")).isFalse();
    }
}
