package com.bifos.assistant.browser.simpleauth.application;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.browser.login.application.dto.SimpleAuthValues;
import com.bifos.assistant.browser.login.domain.SimpleAuthPlan;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

@DisplayName("간편인증 카드가 다시 물을 칸")
class SimpleAuthAsksTest {

    private static final SimpleAuthValues NONE = new SimpleAuthValues(Map.of());
    private static final SimpleAuthPlan.Field PHONE = new SimpleAuthPlan.Field("phone", target("휴대폰 번호"), List.of());
    private static final SimpleAuthPlan WHOLE = new SimpleAuthPlan("auth.example.com", List.of(target("가짜톡")), List.of(PHONE), target("인증 요청"), null);
    private static final SimpleAuthPlan SPLIT = new SimpleAuthPlan("auth.example.com", List.of(target("가짜톡")), List.of(PHONE), target("인증 요청"), null,
        new SimpleAuthPlan.Field("phone_prefix", target("앞자리"), List.of("010", "011")));


    private static SimpleAuthPlan.Target target(String label) {
        return new SimpleAuthPlan.Target("0".repeat(64), label);
    }


    private static SimpleAuthValues phone(String value) {
        return new SimpleAuthValues(Map.of("phone", value.getBytes(StandardCharsets.UTF_8)));
    }


    @Test
    @DisplayName("저장한 번호가 11자리가 아니거나 앞자리가 선택지에 없으면 요청하지 않고 휴대폰 번호 칸을 다시 묻는다")
    void asksAgainForSavedPhoneThatCannotBeSplit() {
        assertThat(SimpleAuthAsks.missing(SPLIT, NONE, phone("0100001234"))).isEqualTo(Set.of("phone"));
        assertThat(SimpleAuthAsks.missing(SPLIT, NONE, phone("01900001234"))).isEqualTo(Set.of("phone"));
        assertThat(SimpleAuthAsks.missing(SPLIT, NONE, phone("010-0000-1234"))).as("구분 기호가 든 번호").isEmpty();
    }


    @Test
    @DisplayName("카드에 넣은 번호를 나눠 넣지 못하면 넣은 값을 다시 확인하라는 오류로 거절하고, 오류에 번호를 담지 않는다")
    void rejectsGivenPhoneThatCannotBeSplit() {
        SimpleAuthValues given = phone("0100001234");

        assertThatThrownBy(() -> SimpleAuthAsks.missing(SPLIT, given, given))
            .isInstanceOfSatisfying(ApiException.class, ex -> assertThat(ex.code()).isEqualTo(ErrorCode.VALIDATION_FAILED))
            .hasMessageNotContaining("0100001234");
    }


    @Test
    @DisplayName("앞자리를 따로 고르지 않는 화면은 번호의 모양을 보지 않는다")
    void leavesWholePhoneAsBefore() {
        assertThat(SimpleAuthAsks.missing(WHOLE, NONE, phone("0100001234"))).isEmpty();
    }
}
