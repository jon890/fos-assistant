package com.bifos.assistant.connector.action.domain.type;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.EnumSet;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** 사람에게 넘기는 종류마다 글과 이름이 채워졌는지 본다. 칸이 빠진 줄은 컴파일되지 않고, 이 테스트는 빈 글과 어긋난 짝을 잡는다. */
class HandoffNeedTest {

    @ParameterizedTest(name = "{0}")
    @EnumSource(HandoffNeed.class)
    @DisplayName("넘기는 종류마다 제목, 이름, 마침 글이 있고 대화에 주는 글은 사이트 이름으로 시작해 다른 일은 두라고 끝난다")
    void everyNeedHasItsRow(HandoffNeed need) {
        assertThat(Stream.of(need.wire(), need.title(), need.label(), need.done())).allSatisfy(text -> assertThat(text).isNotBlank());
        assertThat(need.wire()).isEqualTo(need.name().toLowerCase());
        assertThat(need.doneFor("네이버 쇼핑", true)).isEqualTo("[네이버 쇼핑] " + need.doneText(true) + " 다른 일은 그대로 두세요.");
        assertThat(need.doneFor(null, true)).as("사이트 이름을 모르면 빈 괄호를 남기지 않는다").isEqualTo(need.doneText(true) + " 다른 일은 그대로 두세요.");
        if (need.signIn()) {
            assertThat(need.placeNamesSite()).as("어느 사이트의 로그인인지 이름으로 적는다").isTrue();
        }
    }


    @ParameterizedTest(name = "{0}")
    @EnumSource(HandoffNeed.class)
    @DisplayName("보안 확인과 마지막 단추를 마친 글만 카드가 닫혔으니 남은 일은 화면을 넘기는 카드로 다시 넘기라고 적고, 결제 화면이 아닌 것을 확인하지 못한 카드와 결제, 로그인, 화면 확인 카드에는 적지 않는다")
    void onlyNonPaymentStepsAskForNewCard(HandoffNeed need) {
        boolean asks = EnumSet.of(HandoffNeed.CAPTCHA, HandoffNeed.DEVICE_CHECK, HandoffNeed.BOT_CHECK, HandoffNeed.HUMAN_STEP)
            .contains(need);
        assertThat(need.doneText(true).contains("이 카드는 닫혔어요")).isEqualTo(asks);
        assertThat(need.doneText(true).contains("화면을 넘기는 카드를 새로 띄워")).isEqualTo(asks);
        assertThat(need.doneText(false)).as("결제 화면이었을 수 있는 카드").isEqualTo(need.done());
    }


    @Test
    @DisplayName("종류마다 이름과 마침 글이 서로 달라 비서와 사람이 어느 단계인지 가려 읽는다")
    void namesAndTextsAreDistinct() {
        assertThat(Arrays.stream(HandoffNeed.values()).map(HandoffNeed::label)).doesNotHaveDuplicates();
        assertThat(Arrays.stream(HandoffNeed.values()).map(HandoffNeed::done)).doesNotHaveDuplicates();
    }


    @Test
    @DisplayName("간편인증의 마침 글은 마쳤다고 단정하지 않고 지금 화면을 읽어 \"인증 완료\" 를 직접 누르라고 하고, 멈춘 탭이 닫혀도 이어 간다")
    void simpleAuthReadsTheScreenAgain() {
        assertThat(HandoffNeed.SIMPLE_AUTH.done()).contains("지금 화면을 다시 읽고", "끝난 것은 아닐 수", "인증 완료", "인증을 새로 요청하지")
            .doesNotContain("간편인증을 마쳤어요");
        assertThat(HandoffNeed.SIMPLE_AUTH.needsTab()).isFalse();
    }


    @Test
    @DisplayName("진행할 수 없어 넘긴 화면의 마침 글은 끝났다고 단정하지 않고, 화면을 다시 읽어 사람이 할 일이 남아 있으면 다시 넘기라고 한다")
    void unexpectedPageHandsOverAgain() {
        assertThat(HandoffNeed.UNEXPECTED_PAGE.done()).contains("지금 화면을 다시 읽어", "그대로 남아 있으면", "다시 넘기고", "멈춘 단계부터 이어서")
            .doesNotContain("화면을 확인했어요");
    }


    @Test
    @DisplayName("본인 인증과 마지막 단추는 카드 제목과 같은 이름을 쓴다")
    void labelsMatchTheCardTitle() {
        assertThat(HandoffNeed.DEVICE_CHECK.label()).isEqualTo("본인 인증");
        assertThat(HandoffNeed.HUMAN_STEP.label()).isEqualTo("마지막 단추");
        assertThat(HandoffNeed.DEVICE_CHECK.title()).startsWith(HandoffNeed.DEVICE_CHECK.label());
        assertThat(HandoffNeed.HUMAN_STEP.title()).startsWith(HandoffNeed.HUMAN_STEP.label());
    }


    @Test
    @DisplayName("비서가 스스로 넘길 수 있는 화면은 보안문자, 본인 인증, 사람 확인, 예상 밖 화면뿐이다")
    void agentHandsOnlyBlockedScreens() {
        assertThat(Arrays.stream(HandoffNeed.values()).filter(HandoffNeed::agentMayHand)).containsExactlyInAnyOrder(
            HandoffNeed.CAPTCHA, HandoffNeed.DEVICE_CHECK, HandoffNeed.BOT_CHECK, HandoffNeed.UNEXPECTED_PAGE);
    }


    @Test
    @DisplayName("플러그인 알림은 사람이 쓰는 중과 서비스 연결만 탭 없이 오고, 서비스 연결만 탭을 담지 못한다")
    void noticeTabRules() {
        assertThat(Arrays.stream(HandoffNeed.values()).filter(HandoffNeed::noticeMayOmitTab))
            .containsExactlyInAnyOrder(HandoffNeed.HUMAN_BROWSER, HandoffNeed.CONNECTION);
        assertThat(Arrays.stream(HandoffNeed.values()).filter(need -> !need.noticeMayCarryTab())).containsExactly(HandoffNeed.CONNECTION);
    }


    @ParameterizedTest(name = "{0}")
    @EnumSource(HandoffNeed.class)
    @DisplayName("그만둔 글은 결제 카드만 결제하지 않았다고 적고 나머지는 일을 그만뒀다고만 적는다")
    void onlyPaymentSaysItWasNotPaid(HandoffNeed need) {
        boolean payment = need == HandoffNeed.PAYMENT;
        assertThat(need.stoppedNotice()).isEqualTo(payment ? "결제는 하지 않고 그만뒀어요." : "일은 그만뒀어요.");
        assertThat(need.stoppedReply()).isEqualTo(payment ? "사용자가 카드에서 결제하지 않고 이 일을 그만뒀어요." : "사용자가 카드에서 이 일을 그만뒀어요.");
    }
}
