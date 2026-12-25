package com.bifos.assistant.browser.loginattempt.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("한 일의 자동 로그인 기회")
class WorkLoginLogTest {

    private static final String SITE = "naver.com";
    private final WorkLoginLog empty = WorkLoginLog.parse(null);


    @Test
    @DisplayName("처음 한 번 로그인하고, 성공한 로그인이 풀리면 한 번만 더 하며, 세 번째는 하지 않는다")
    void onceAndOnceMoreAfterSuccess() {
        WorkLoginLog first = empty.begin(SITE, "a").orElseThrow().finish(SITE, "a", true).orElseThrow();
        assertThat(first.allows(SITE)).isTrue();

        WorkLoginLog second = first.begin(SITE, "b").orElseThrow().finish(SITE, "b", true).orElseThrow();

        assertThat(second.allows(SITE)).isFalse();
        assertThat(second.begin(SITE, "c")).isEmpty();
    }


    @Test
    @DisplayName("실패한 로그인은 다시 하지 않고, 다른 사이트의 기회는 그대로다")
    void failureStopsOnlyThatSite() {
        WorkLoginLog failed = empty.begin(SITE, "a").orElseThrow().finish(SITE, "a", false).orElseThrow();

        assertThat(failed.allows(SITE)).isFalse();
        assertThat(failed.allows("kakao.com")).isTrue();
    }


    @Test
    @DisplayName("값을 넣는 중에 서버가 다시 떠 결과를 모르면 다시 하지 않는다")
    void unknownResultStops() {
        WorkLoginLog restored = WorkLoginLog.parse(empty.begin(SITE, "a").orElseThrow().toJson());

        assertThat(restored.allows(SITE)).isFalse();
    }


    @Test
    @DisplayName("값을 넣기 전에 그만두면 쓰지 않은 기회를 돌려준다")
    void undoGivesTheChanceBack() {
        assertThat(empty.begin(SITE, "a").orElseThrow().undo(SITE, "a").orElseThrow().allows(SITE)).isTrue();

        WorkLoginLog done = empty.begin(SITE, "a").orElseThrow().finish(SITE, "a", true).orElseThrow();
        WorkLoginLog undone = done.begin(SITE, "b").orElseThrow().undo(SITE, "b").orElseThrow();
        assertThat(undone.allows(SITE)).isTrue();
    }


    @Test
    @DisplayName("늦게 온 앞 시도의 결과는 적지 않는다")
    void lateResultIsIgnored() {
        WorkLoginLog second = empty.begin(SITE, "a").orElseThrow().finish(SITE, "a", true).orElseThrow().begin(SITE, "b").orElseThrow();

        assertThat(second.finish(SITE, "a", false)).isEmpty();
        assertThat(second.undo(SITE, "a")).isEmpty();
    }


    @Test
    @DisplayName("읽지 못하는 기록은 처음부터 다시 세지 않고 오류로 알린다")
    void unreadableLogIsAnError() {
        assertThatThrownBy(() -> WorkLoginLog.parse("{broken")).isInstanceOf(IllegalStateException.class);
    }
}
