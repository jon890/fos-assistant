package com.bifos.assistant.connector.action.domain;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 넘겨받은 화면의 비서 글을 다듬는 규칙을 본다(docs/features/browser/handoff-screen/design.md 의 「서버의 비서 글(3번)」 2, 스펙 DECISION18). */
@DisplayName("넘겨받은 화면의 비서 글 다듬기")
class HandoffGuidesTest {

    @Test
    @DisplayName("40자 글은 그대로 두고, 41자 글은 39자에 「…」 를 붙여 40자로 만든다")
    void cutsAfterForty() {
        String forty = "가".repeat(40);
        assertThat(HandoffGuides.clean(forty)).contains(forty);
        assertThat(HandoffGuides.clean("가".repeat(41))).contains("가".repeat(39) + "…");
    }


    @Test
    @DisplayName("글자 수는 코드 포인트로 센다. 그림 글자 41개도 39개에 「…」 다")
    void countsCodePoints() {
        String emoji = "😀";
        assertThat(HandoffGuides.clean(emoji.repeat(41))).contains(emoji.repeat(39) + "…");
    }


    @Test
    @DisplayName("줄바꿈, 제어 문자, 방향 바꿈과 영폭 문자는 빈칸 하나로 바꾸고 앞뒤 빈칸을 지운다")
    void replacesHiddenCharacters() {
        assertThat(HandoffGuides.clean("  인증\n번호\t를‮넣어​주세요\r\n ")).contains("인증 번호 를 넣어 주세요");
    }


    @Test
    @DisplayName("비었거나 숨은 문자와 빈칸뿐이거나 null 이면 글이 없는 것으로 본다")
    void blankIsEmpty() {
        assertThat(HandoffGuides.clean(null)).isEmpty();
        assertThat(HandoffGuides.clean("")).isEmpty();
        assertThat(HandoffGuides.clean(" \n​  ")).isEmpty();
    }
}
