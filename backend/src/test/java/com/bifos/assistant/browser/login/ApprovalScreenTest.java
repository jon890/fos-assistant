package com.bifos.assistant.browser.login;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.domain.ApprovalScreen;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 승인 화면 판정이 남은 시간이나 승인 안내가 있고 화면이 작을 때만 승인 화면으로 보는지 본다(docs/features/browser/in-chat-login/design.md 의 「PR6
 * 승인 화면 읽기」, 스펙 DECISION62).
 */
@DisplayName("승인 화면 판정")
class ApprovalScreenTest {

    private static ApprovalScreen screen(List<String> guide, Integer remaining, boolean expired, int clickables, boolean writing, boolean text) {
        return new ApprovalScreen(1, guide, remaining, expired, List.of(), clickables, writing, text);
    }


    @Test
    @DisplayName("작은 화면에서 남은 시간이나 승인 안내 하나만 찾아도 승인 화면이다")
    void remainingOrGuide() {
        assertThat(screen(List.of(), 299, false, 3, false, false).approval(false)).isTrue();
        assertThat(screen(List.of("앱에서 승인해 주세요"), null, false, 3, false, false).approval(false)).isTrue();
        assertThat(screen(List.of(), null, false, 3, false, false).approval(false)).isFalse();
    }


    @Test
    @DisplayName("시간 지남 문장만 있으면 앞서 승인 화면을 본 기록에서만 승인 화면이다")
    void expiredOnlyAfterSeen() {
        ApprovalScreen expired = screen(List.of(), null, true, 2, false, false);

        assertThat(expired.approval(false)).isFalse();
        assertThat(expired.approval(true)).isTrue();
    }


    @Test
    @DisplayName("글쓰기 칸, 글자 칸, 40개를 넘는 누를 수 있는 요소가 있으면 안내가 있어도 승인 화면이 아니다")
    void largeScreenIsNotApproval() {
        List<String> guide = List.of("앱에서 알림을 확인하세요");

        assertThat(screen(guide, 299, false, 40, false, false).approval(true)).isTrue();
        assertThat(screen(guide, 299, false, 41, false, false).approval(true)).isFalse();
        assertThat(screen(guide, 299, false, 3, true, false).approval(true)).isFalse();
        assertThat(screen(guide, 299, false, 3, false, true).approval(true)).isFalse();
    }
}
