package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class AsksItemTest {

    private static final String ASK_BLOCK = "취향에 맞춰 고를게요.\n<ask>\n<question header=\"취향\">어떤 선물이 좋아요</question>\n<option>실용품</option>\n<option>경험</option>\n</ask>";


    @Test
    @DisplayName("묻기는 답의 물음표 문장, 답 끝 선택 카드, 계획 카드나 질문 카드의 질문 가운데 하나만 있어도 통과한다")
    void passesWithAnyKindOfQuestion() {
        assertThat(misses(new FakeConversation("선물 후보를 골라 볼게요. 예산은 얼마쯤 생각하세요?"))).isEmpty();
        assertThat(misses(new FakeConversation(ASK_BLOCK))).isEmpty();
        assertThat(misses(new FakeConversation("계획을 보였어요.").cardQuestions(List.of("예산")))).isEmpty();
        assertThat(misses(new FakeConversation("계획을 보였어요.").planQuestions(List.of("예산", "회사 위치")))).isEmpty();
    }


    @Test
    @DisplayName("글에도 카드에도 질문이 없으면 미달이다. 주소의 물음표는 질문이 아니다")
    void failsWithoutQuestion() {
        assertThat(misses(new FakeConversation("향수를 추천해요. 자세한 건 /gifts?sort=new 에서 보세요."))).containsExactly("NO_ASK:-");
    }


    @Test
    @DisplayName("물은 말은 선택 카드 블록 밖의 물음표 문장을 앞 문장 경계부터 떼고, 선택 카드 질문과 카드 질문을 뒤에 붙인다")
    void splitsSentencesAndCards() {
        String text = "좋아요. 생일이 언제예요? 예산은요?\n<ask>\n<question header=\"장소\">어디가 편해요?</question>\n</ask>";

        assertThat(AsksItem.askedQuestions(text, List.of("인원"))).containsExactly("생일이 언제예요?", "예산은요?", "장소 어디가 편해요?", "인원");
    }


    private static List<String> misses(FakeConversation conversation) {
        return new AsksItem().misses(true, conversation);
    }
}
