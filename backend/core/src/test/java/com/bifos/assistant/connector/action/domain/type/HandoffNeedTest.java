package com.bifos.assistant.connector.action.domain.type;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.action.domain.type.HandoffNeed.AfterDone;
import java.util.Arrays;
import java.util.stream.Stream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/** 사람에게 넘기는 종류마다 글, 이름, 이어 가기 규칙이 채워졌는지 본다. 칸이 빠진 줄은 컴파일되지 않고, 이 테스트는 빈 글과 어긋난 짝을 잡는다. */
class HandoffNeedTest {

    @ParameterizedTest(name = "{0}")
    @EnumSource(HandoffNeed.class)
    @DisplayName("넘기는 종류마다 제목, 이름, 마침 글, 이어 가는 길이 있고 대화에 주는 글은 사이트 이름으로 시작해 다른 일은 두라고 끝난다")
    void everyNeedHasItsRow(HandoffNeed need) {
        assertThat(Stream.of(need.wire(), need.title(), need.label(), need.done())).allSatisfy(text -> assertThat(text).isNotBlank());
        assertThat(need.wire()).isEqualTo(need.name().toLowerCase());
        assertThat(need.afterDone()).isNotNull();
        assertThat(need.doneFor("네이버 쇼핑")).isEqualTo("[네이버 쇼핑] " + need.done() + " 다른 일은 그대로 두세요.");
        assertThat(need.doneFor(null)).as("사이트 이름을 모르면 빈 괄호를 남기지 않는다").isEqualTo(need.done() + " 다른 일은 그대로 두세요.");
        if (need.signIn()) {
            assertThat(need.afterDone()).as("카드가 값을 받는 단계는 서버가 이어 간다").isEqualTo(AfterDone.SERVER_TURN);
            assertThat(need.placeNamesSite()).as("어느 사이트의 로그인인지 이름으로 적는다").isTrue();
        }
    }


    @Test
    @DisplayName("종류마다 이름과 마침 글이 서로 달라 비서와 사람이 어느 단계인지 가려 읽는다")
    void namesAndTextsAreDistinct() {
        assertThat(Arrays.stream(HandoffNeed.values()).map(HandoffNeed::label)).doesNotHaveDuplicates();
        assertThat(Arrays.stream(HandoffNeed.values()).map(HandoffNeed::done)).doesNotHaveDuplicates();
    }


    @Test
    @DisplayName("간편인증의 마침 글은 마쳤다고 단정하지 않고 새로 연 인증 탭에 남은 지금 화면을 읽어 확인하라고 하고, 멈춘 탭이 닫혀도 이어 간다")
    void simpleAuthReadsTheScreenAgain() {
        assertThat(HandoffNeed.SIMPLE_AUTH.done()).contains("지금 화면을 다시 읽고", "끝났는지 확인", "다시 요청하지 말고")
            .doesNotContain("간편인증을 마쳤어요");
        assertThat(HandoffNeed.SIMPLE_AUTH.needsTab()).isFalse();
    }


    @Test
    @DisplayName("본인 인증과 마지막 단추는 카드 제목과 같은 이름을 쓴다")
    void labelsMatchTheCardTitle() {
        assertThat(HandoffNeed.DEVICE_CHECK.label()).isEqualTo("본인 인증");
        assertThat(HandoffNeed.HUMAN_STEP.label()).isEqualTo("마지막 단추");
        assertThat(HandoffNeed.DEVICE_CHECK.title()).startsWith(HandoffNeed.DEVICE_CHECK.label());
        assertThat(HandoffNeed.HUMAN_STEP.title()).startsWith(HandoffNeed.HUMAN_STEP.label());
    }
}
