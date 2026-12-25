package com.bifos.assistant.browser.login.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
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
    @DisplayName("안내 창의 이름에도 쓰이는 낱말은 창을 닫는 글에서만 보지 않고, 혜택이나 쿠폰을 받거나 다른 일을 함께 하겠다는 글과 동의, 수신은 그때도 걸린다")
    void noticeWordsPassOnlyForNotice() {
        assertThat(ConsentWords.mentions("광고 닫기")).isTrue();
        assertThat(List.of("광고 닫기", "오늘 하루 이벤트 보지 않기", "광고 다시 보지 않기", "이벤트 다시 보지 않고 닫기", "광고 보지 않고 창 닫기", "최고 혜택 닫기", "이벤트 배너 닫기", "Close promotion", "닫기", "로그인"))
            .noneMatch(ConsentWords::mentionsUnlessClosing);
        assertThat(List.of("혜택 소식 받기", "쿠폰 받기", "이벤트 참여", "혜택 받고 닫기", "이벤트 참여하지 않고 쿠폰만 받기", "광고 보지 않고 쿠폰 신청하기", "광고 수신 후 닫기", "이벤트 약관 동의", "약관 동의하고 닫기",
            "이벤트 참여하고 닫기", "쿠폰 다운로드 후 닫기", "혜택 확인하고 오늘 하루 보지 않기", "쿠폰 발급하고 창 닫기",
            "쿠폰 발급 후 창 닫기", "이벤트 응모하면서 닫기", "Accept offers and close", "Accept offers then close"))
                .allMatch(ConsentWords::mentionsUnlessClosing);
    }
}
