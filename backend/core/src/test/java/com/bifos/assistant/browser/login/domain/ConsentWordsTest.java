package com.bifos.assistant.browser.login.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 유지 선택을 누르기 전에 보는 동의 낱말 확인(docs/features/browser/login-keep/design.md 의 「켜고 누르는 경계」)을 본다. */
@DisplayName("동의 낱말 확인")
class ConsentWordsTest {

    @Test
    @DisplayName("유지 선택만 말하는 글은 통과하고, 유지와 마케팅 동의가 묶인 글과 혜택 알림이 든 글은 걸린다")
    void blocksOnlyConsentMixedText() {
        assertThat(ConsentWords.mentions("로그인 상태 유지")).isFalse();
        assertThat(ConsentWords.mentions("Keep me signed in")).isFalse();
        assertThat(ConsentWords.mentions("이 기기에서 다시 묻지 않기")).isFalse();
        assertThat(ConsentWords.mentions("자동 로그인(마케팅 정보 수신에 동의합니다)")).isTrue();
        assertThat(ConsentWords.mentions("로그인 유지하고 혜택 알림 받기")).isTrue();
        assertThat(ConsentWords.mentions("Keep me signed in and send me OFFERS")).isTrue();
        assertThat(ConsentWords.mentions("이용 약 관에 동의")).isTrue();
    }


    @Test
    @DisplayName("글이 없으면 걸리지 않는다")
    void emptyTextPasses() {
        assertThat(ConsentWords.mentions(null)).isFalse();
        assertThat(ConsentWords.mentions("  ")).isFalse();
    }


    @Test
    @DisplayName("안내 창의 이름에도 쓰이는 낱말은 로그인 입구를 가린 창을 닫을 때만 보지 않고, 동의와 수신은 그때도 걸린다")
    void noticeWordsPassOnlyForNotice() {
        assertThat(ConsentWords.mentions("광고 닫기")).isTrue();
        assertThat(ConsentWords.mentionsBesidesNotice("광고 닫기")).isFalse();
        assertThat(ConsentWords.mentionsBesidesNotice("광고 수신 후 닫기")).isTrue();
        assertThat(ConsentWords.mentionsBesidesNotice("이벤트 약관 동의")).isTrue();
    }
}
