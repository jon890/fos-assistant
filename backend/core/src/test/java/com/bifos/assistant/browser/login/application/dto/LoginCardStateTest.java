package com.bifos.assistant.browser.login.application.dto;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.domain.type.LoginStep;
import java.util.List;
import org.assertj.core.api.SoftAssertions;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 로그인 카드 상태를 복사할 때 그림, 공개 이름, 누르지 못함 안내, 덧붙이는 안내, 값을 넣지 않은 까닭 가운데 바꾸지 않은 값이 남는지 본다. */
@DisplayName("로그인 카드의 그림과 공개 이름과 누르지 못함 안내")
class LoginCardStateTest {

    private static final String ICON = "data:image/png;base64,ICON";
    private static final String OTHER_ICON = "data:image/png;base64,NEXT";
    private static final String PUBLIC_NAME = "공개 쇼핑몰";
    private static final String OTHER_PUBLIC_NAME = "다른 공개 이름";
    private static final String UNPRESSED = "네이버";
    private static final String OTHER_UNPRESSED = "카카오";
    private static final String REFUSED = LoginCardState.RefusedReason.SITE_CHANGED;
    private static final String REFUSED_SITE = "example.net";
    private static final String HINT = LoginCardMarks.NOT_DONE;


    @Test
    @DisplayName("공개 이름과 그림을 붙이면 누르지 못함 안내가 남고, 안내를 붙이면 그림과 공개 이름이 남는다")
    void displayAndUnpressedKeepTheOtherFields() {
        LoginCardState shown = base().withUnpressed(UNPRESSED, LoginProviderPressFailure.SCREEN_UNAVAILABLE).withDisplay(OTHER_PUBLIC_NAME, OTHER_ICON, null);
        assertThat(shown.unpressed()).isEqualTo(UNPRESSED);
        assertThat(shown.unpressedReason()).isEqualTo(LoginProviderPressFailure.SCREEN_UNAVAILABLE);
        assertThat(shown.faviconDataUri()).isEqualTo(OTHER_ICON);
        assertThat(shown.publicSiteName()).isEqualTo(OTHER_PUBLIC_NAME);

        LoginCardState sameName = base().withUnpressed(UNPRESSED, LoginProviderPressFailure.SCREEN_UNAVAILABLE).withDisplay("example.com", OTHER_ICON, null);
        assertThat(sameName.unpressed()).isEqualTo(UNPRESSED);
        assertThat(sameName.faviconDataUri()).isEqualTo(OTHER_ICON);
        assertThat(sameName.publicSiteName()).isNull();

        LoginCardState pressed = filled().withUnpressed(OTHER_UNPRESSED, LoginProviderPressFailure.BUTTON_UNAVAILABLE);
        assertThat(pressed.faviconDataUri()).isEqualTo(ICON);
        assertThat(pressed.publicSiteName()).isEqualTo(PUBLIC_NAME);
        assertThat(pressed.unpressed()).isEqualTo(OTHER_UNPRESSED);
        assertThat(pressed.unpressedReason()).isEqualTo(LoginProviderPressFailure.BUTTON_UNAVAILABLE);
        assertThat(pressed.screen()).isEqualTo(LoginCardState.PRIMARY);
    }


    @Test
    @DisplayName("접힌 카드는 그림과 공개 이름을 남기고 누르지 못함 안내와 덧붙이는 안내, 값을 넣지 않은 까닭을 비운다")
    void workingKeepsIconAndPublicName() {
        LoginCardState working = filled().withHint(HINT).withRefusedReason(REFUSED, REFUSED_SITE).asWorking("credentials");

        assertThat(working.faviconDataUri()).isEqualTo(ICON);
        assertThat(working.publicSiteName()).isEqualTo(PUBLIC_NAME);
        assertThat(working.unpressed()).isNull();
        assertThat(working.unpressedReason()).isNull();
        assertThat(working.hint()).isNull();
        assertThat(working.refusedReason()).isNull();
        assertThat(working.refusedSite()).isNull();
        assertThat(working.step()).isEqualTo(LoginStep.WORKING);
    }


    @Test
    @DisplayName("나머지 복사 메서드는 그림과 공개 이름과 누르지 못함 안내와 덧붙이는 안내와 값을 넣지 않은 까닭을 그대로 둔다")
    void otherCopiesKeepIconPublicNameAndUnpressed() {
        LoginCardState card = filled().withHint(HINT).withRefusedReason(REFUSED, REFUSED_SITE);
        SoftAssertions softly = new SoftAssertions();
        keepsAll(softly, "withoutTab", card.withoutTab());
        keepsAll(softly, "withProviders", card.withProviders(List.of(new LoginCardState.Choice("1", "네이버", "네이버로 로그인", "naver.com"))));
        keepsAll(softly, "withMethod", card.withMethod(new LoginCardState.Choice("1", "네이버", "네이버로 로그인", "naver.com")));
        keepsAll(softly, "withScreen", card.withScreen(LoginCardState.SECONDARY));
        keepsAll(softly, "withSteps", card.withSteps(List.of(new LoginCardState.CodeRequest("r1", "인증번호 받기", false)), "보안 질문", null));
        keepsAll(softly, "withConsent", card.withConsent(new LoginCardState.Consent(List.of("이메일"), "allow"), List.of(new LoginCardState.Account("a1", List.of("회원")))));
        keepsAll(softly, "withNotice", card.withNotice("안내"));
        keepsAll(softly, "withHumanMethod", card.withHumanMethod("휴대폰 앱 승인"));
        keepsAll(softly, "withHumanTitle", card.withHumanTitle("이미 가입한 계정이 있어요"));
        keepsAll(softly, "withChoices", card.withChoices(List.of(new LoginApproval.Action("a1", "다시", false, null))));
        keepsAll(softly, "withSite", card.withSite("거절 문구", "unverified"));
        softly.assertThat(card.withHint(LoginCardMarks.CHECKING).refusedReason()).as("withHint").isEqualTo(REFUSED);
        softly.assertThat(card.withHint(LoginCardMarks.CHECKING).refusedSite()).as("withHint").isEqualTo(REFUSED_SITE);
        LoginCardState unpressed = card.withUnpressed(OTHER_UNPRESSED, LoginProviderPressFailure.BUTTON_UNAVAILABLE);
        softly.assertThat(unpressed.hint()).as("withUnpressed").isEqualTo(HINT);
        softly.assertThat(unpressed.refusedReason()).as("withUnpressed").isEqualTo(REFUSED);
        softly.assertThat(unpressed.refusedSite()).as("withUnpressed").isEqualTo(REFUSED_SITE);
        LoginCardState shown = card.withDisplay(OTHER_PUBLIC_NAME, OTHER_ICON, null);
        softly.assertThat(shown.hint()).as("withDisplay").isEqualTo(HINT);
        softly.assertThat(shown.refusedReason()).as("withDisplay").isEqualTo(REFUSED);
        softly.assertThat(shown.refusedSite()).as("withDisplay").isEqualTo(REFUSED_SITE);
        softly.assertAll();
    }


    private static void keepsAll(SoftAssertions softly, String method, LoginCardState card) {
        softly.assertThat(card.faviconDataUri()).as(method).isEqualTo(ICON);
        softly.assertThat(card.publicSiteName()).as(method).isEqualTo(PUBLIC_NAME);
        softly.assertThat(card.unpressed()).as(method).isEqualTo(UNPRESSED);
        softly.assertThat(card.unpressedReason()).as(method).isEqualTo(LoginProviderPressFailure.PRESS_UNCONFIRMED);
        softly.assertThat(card.refusedReason()).as(method).isEqualTo(REFUSED);
        softly.assertThat(card.refusedSite()).as(method).isEqualTo(REFUSED_SITE);
        softly.assertThat(card.hint()).as(method).isEqualTo(HINT);
    }


    private static LoginCardState filled() {
        return base().withDisplay(PUBLIC_NAME, ICON, null).withUnpressed(UNPRESSED, LoginProviderPressFailure.PRESS_UNCONFIRMED);
    }


    private static LoginCardState base() {
        return new LoginCardState("example.com", "example.com", LoginStep.CREDENTIALS, List.of(), null, "TAB1");
    }
}
