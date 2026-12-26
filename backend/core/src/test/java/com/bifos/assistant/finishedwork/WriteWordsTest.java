package com.bifos.assistant.finishedwork;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.finishedwork.domain.AskSummary;
import com.bifos.assistant.finishedwork.domain.FirstSentence;
import com.bifos.assistant.finishedwork.domain.WriteAction;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 비서가 한 일의 제목과 부탁한 말, 동작 이름(todo-screen 스펙 DECISION25). */
class WriteWordsTest {
    @Test
    @DisplayName("앞에 붙은 부르는 이름과 대답 말은 문장 부호가 뒤따를 때만 뗀다")
    void sentenceWithoutCall() {
        assertThat(FirstSentence.withoutCall("지수야, 일정을 넣었어. 더 있어?", "지수")).isEqualTo("일정을 넣었어.");
        assertThat(FirstSentence.withoutCall("**네!** 지수님~ 일정을 넣었어요.", "지수")).isEqualTo("일정을 넣었어요.");
        assertThat(FirstSentence.withoutCall("응!\n\n일정을 넣었어.", "지수")).isEqualTo("일정을 넣었어.");
        assertThat(FirstSentence.withoutCall("지수 생일을 넣었어.", "지수")).isEqualTo("지수 생일을 넣었어.");
        assertThat(FirstSentence.withoutCall("네이버 예약을 넣었어.", null)).isEqualTo("네이버 예약을 넣었어.");
        assertThat(FirstSentence.withoutCall("민준아, 일정을 넣었어.", null)).isEqualTo("민준아, 일정을 넣었어.");
    }


    @Test
    @DisplayName("떼고 남는 글이 없거나 답이 없으면 없음이고, 이름의 특수 글자는 글자 그대로 본다")
    void nothingLeft() {
        assertThat(FirstSentence.withoutCall("네, 지수야!", "지수")).isNull();
        assertThat(FirstSentence.withoutCall(null, "지수")).isNull();
        assertThat(FirstSentence.withoutCall("A+(b, 넣었어.", "A+(b")).isEqualTo("넣었어.");
    }


    @Test
    @DisplayName("한도 경계에 이모지가 걸친 제목은 이모지를 반으로 자르지 않는다")
    void emojiAtLimit() {
        String kept = "가".repeat(FirstSentence.LIMIT - 1) + "🍰";

        assertThat(FirstSentence.withoutCall(kept, null)).isEqualTo(kept);
        assertThat(FirstSentence.withoutCall(kept + "나", null)).isEqualTo(kept + "…");
    }


    @Test
    @DisplayName("부탁한 말은 줄바꿈을 한 칸으로 잇고 한도를 넘으면 글자를 쪼개지 않고 자른다")
    void askSummary() {
        assertThat(AskSummary.of(List.of("허니플로는\n\n케이크 가게야", " 분류해줘 "))).isEqualTo("허니플로는 케이크 가게야 분류해줘");
        assertThat(AskSummary.of(List.of())).isNull();
        assertThat(AskSummary.of(List.of(" \n "))).isNull();
        assertThat(AskSummary.of(List.of("🍰".repeat(FirstSentence.LIMIT)))).isEqualTo("🍰".repeat(FirstSentence.LIMIT));
        assertThat(AskSummary.of(List.of("🍰".repeat(FirstSentence.LIMIT + 1)))).isEqualTo("🍰".repeat(FirstSentence.LIMIT) + "…");
    }


    @Test
    @DisplayName("비서의 제안으로 시작한 부탁은 머리와 근거를 빼고 목표 글부터 보인다")
    void askSummarySkipsSuggestionHead() {
        assertThat(AskSummary.of(List.of("비서의 제안\n교환 기한이 금요일이에요\n\n교환 방법을 확인해 줘"))).isEqualTo("교환 방법을 확인해 줘");
    }


    @Test
    @DisplayName("동작 이름은 요약에서 대상과 했다를 뺀 말이고, 띄어 쓴 옛 요약도 읽으며 꼴이 다르면 남은 말 그대로다")
    void writeAction() {
        assertThat(WriteAction.of("가계부", "가계부에서 지출 기록 수정을 했다")).isEqualTo("지출 기록 수정");
        assertThat(WriteAction.of("Gmail", "Gmail 에서 메일 보내기를 했다")).isEqualTo("메일 보내기");
        assertThat(WriteAction.of("a.example.com", "a.example.com에서 글자를 넣었다")).isEqualTo("글자를 넣었다");
        assertThat(WriteAction.of(null, "메일을 보냈다")).isEqualTo("메일을 보냈다");
        assertThat(WriteAction.of("가계부", "가계부를 고쳤다")).isEqualTo("가계부를 고쳤다");
    }
}
