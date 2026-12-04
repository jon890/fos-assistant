package com.bifos.assistant.shared;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.shared.util.KoreanParticles;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class KoreanParticlesTest {

    @Test
    @DisplayName("한글 끝 글자는 받침으로 고르고 바로 붙인다")
    void hangulAttachesDirectly() {
        assertThat(KoreanParticles.attach("네이버 쇼핑", "을", "를")).isEqualTo("네이버 쇼핑을");
        assertThat(KoreanParticles.attach("메모", "을", "를")).isEqualTo("메모를");
        assertThat(KoreanParticles.closed("웹")).isTrue();
    }


    @Test
    @DisplayName("영어와 숫자 끝 글자는 읽는 소리로 고르고 한 칸 띄운다")
    void latinAndDigitsAreSpaced() {
        assertThat(KoreanParticles.attach("Gmail", "을", "를")).isEqualTo("Gmail 을");
        assertThat(KoreanParticles.attach("Kakao", "을", "를")).isEqualTo("Kakao 를");
        assertThat(KoreanParticles.attach("Notion3", "을", "를")).isEqualTo("Notion3 을");
        assertThat(KoreanParticles.attach("Box2", "을", "를")).isEqualTo("Box2 를");
    }


    @Test
    @DisplayName("받침을 모르는 끝 글자는 두 조사를 함께 쓰고, 빈 글은 모른다")
    void unknownEndingUsesBoth() {
        assertThat(KoreanParticles.attach("메일)", "을", "를")).isEqualTo("메일) 을(를)");
        assertThat(KoreanParticles.closed("")).isNull();
        assertThat(KoreanParticles.closed(null)).isNull();
    }
}
