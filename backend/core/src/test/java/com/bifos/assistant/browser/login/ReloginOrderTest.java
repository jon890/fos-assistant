package com.bifos.assistant.browser.login;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.domain.LoginMethod;
import com.bifos.assistant.browser.login.domain.ReloginOrder;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Predicate;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 바로 로그인의 후보와 차례가 설계 표대로인지 본다(docs/features/browser/in-chat-login/design.md 의 「PR9 저장한 방식으로 바로 로그인」, 스펙 REQ26,
 * DECISION79, DECISION88).
 */
@DisplayName("바로 로그인의 방식 차례")
class ReloginOrderTest {

    private static final Instant OLD = Instant.parse("2026-11-01T00:00:00Z");
    private static final Instant NEW = Instant.parse("2026-12-01T00:00:00Z");
    private static final Predicate<String> NONE = site -> false;
    private static final LoginMethod.Option GOOGLE = new LoginMethod.Option("Google", "Google로 계속", "google.com");
    private static final LoginMethod.Option KAKAO = new LoginMethod.Option("카카오", "카카오로 계속", "kakao.com");
    private static final LoginMethod.Option APPLE = new LoginMethod.Option("Apple", "Apple로 계속", "apple.com");


    private static ReloginOrder.Row values(Instant lastUsedAt) {
        return new ReloginOrder.Row(true, true, LoginMethod.site(), lastUsedAt, 0);
    }


    private static List<String> names(List<ReloginOrder.Way> ways) {
        return ways.stream().map(way -> way.siteValues() ? "site" : way.provider().site()).toList();
    }


    @Test
    @DisplayName("사이트 줄에 기억한 방식이 먼저이고, 그다음은 마지막 사용이 늦은 차례이며, 넷째 방식은 빠진다")
    void rememberedFirstThenRecent() {
        ReloginOrder.Row site = new ReloginOrder.Row(true, true, LoginMethod.provider("카카오로 계속", "카카오", "kakao.com", List.of()), OLD, 0);
        Map<String, ReloginOrder.Row> rows = Map.of("google.com", values(NEW), "kakao.com", values(OLD), "apple.com", values(OLD.minusSeconds(1)));

        List<ReloginOrder.Way> ways = ReloginOrder.order(site, true, List.of(GOOGLE, KAKAO, APPLE), rows, NONE);

        assertThat(names(ways)).containsExactly("kakao.com", "google.com", "site");
    }


    @Test
    @DisplayName("사이트 줄이 없어도 저장한 제공자가 화면에 있으면 후보이고, 저장 줄이 없는 제공자는 빠진다")
    void savedProviderWithoutSiteRow() {
        assertThat(names(ReloginOrder.order(null, true, List.of(KAKAO, GOOGLE), Map.of("google.com", values(NEW)), NONE)))
            .containsExactly("google.com");
    }


    @Test
    @DisplayName("사이트 줄의 스위치가 꺼졌으면 빈 목록이다")
    void siteSwitchOff() {
        ReloginOrder.Row off = new ReloginOrder.Row(false, true, LoginMethod.site(), NEW, 0);

        assertThat(ReloginOrder.order(off, true, List.of(GOOGLE), Map.of("google.com", values(NEW)), NONE)).isEmpty();
    }


    @Test
    @DisplayName("제공자 줄의 스위치가 꺼졌거나 공개 웹 주소가 아니면 빠지고, 기억한 방식이 아닌 제공자는 값을 넣을 수 없으면(다시 확인 필요, 상한) 빠진다")
    void excludedProviders() {
        ReloginOrder.Row off = new ReloginOrder.Row(false, true, LoginMethod.site(), NEW, 0);
        ReloginOrder.Row recheck = new ReloginOrder.Row(true, false, LoginMethod.site(), NEW, 0);
        Map<String, ReloginOrder.Row> rows = Map.of("google.com", off, "kakao.com", recheck, "apple.com", values(NEW));

        assertThat(ReloginOrder.order(null, true, List.of(GOOGLE, KAKAO, APPLE), rows, "apple.com"::equals)).isEmpty();
    }


    @Test
    @DisplayName("기억한 방식의 제공자는 그 줄이 다시 확인 필요이거나 줄이 없어도 남고(제공자 세션), 스위치가 꺼졌으면 빠진다")
    void rememberedProviderKeepsWithoutValues() {
        ReloginOrder.Row site = new ReloginOrder.Row(true, false, LoginMethod.provider("카카오로 계속", "카카오", "kakao.com", List.of()), OLD, 0);
        ReloginOrder.Row recheck = new ReloginOrder.Row(true, false, LoginMethod.site(), NEW, 0);

        assertThat(names(ReloginOrder.order(site, true, List.of(KAKAO), Map.of("kakao.com", recheck), NONE))).containsExactly("kakao.com");
        assertThat(names(ReloginOrder.order(site, true, List.of(KAKAO), Map.of(), NONE))).containsExactly("kakao.com");
        ReloginOrder.Row off = new ReloginOrder.Row(false, true, LoginMethod.site(), NEW, 0);
        assertThat(ReloginOrder.order(site, true, List.of(KAKAO), Map.of("kakao.com", off), NONE)).isEmpty();
    }


    @Test
    @DisplayName("사이트 자체 아이디는 판단이 아이디나 비밀번호 칸을 골랐을 때만 후보이고, 제공자 등록 도메인 없이 기억한 옛 방식은 이름표로 같은 제공자를 찾는다")
    void siteValuesNeedFieldsAndOldMethodMatchesByName() {
        assertThat(ReloginOrder.order(values(NEW), false, List.of(), Map.of(), NONE)).isEmpty();

        ReloginOrder.Row old = new ReloginOrder.Row(true, false, LoginMethod.provider("카카오 로그인", "카카오", List.of()), OLD, 0);
        assertThat(names(ReloginOrder.order(old, true, List.of(KAKAO), Map.of(), NONE))).containsExactly("kakao.com");
    }


    @Test
    @DisplayName("판단이 정한 제공자 등록 도메인이 대문자나 끝 점이 붙어도 같은 줄을 찾는다")
    void providerSiteIsNormalized() {
        LoginMethod.Option upper = new LoginMethod.Option("Google", "Google로 계속", "Google.com.");

        assertThat(ReloginOrder.order(null, true, List.of(upper), Map.of("google.com", values(NEW)), NONE)).hasSize(1);
    }
}
