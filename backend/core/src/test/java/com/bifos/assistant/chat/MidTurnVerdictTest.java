package com.bifos.assistant.chat;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.chat.nextturn.application.dto.MidTurnVerdict;
import com.bifos.assistant.chat.nextturn.application.dto.MidTurnVerdict.Action;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 판단 실행의 답을 코드가 확인하는 규칙을 본다(mid-turn-message 설계 「판단 결과」). 애매하거나 실패하면 멈추지 않고 도는 답에 넣는다. */
class MidTurnVerdictTest {

    private static final Set<String> CARDS = Set.of("work:12", "task:7");


    @Test
    @DisplayName("방향 바꾸기, 새 요청, 지금 답 멈추기, 맡긴 일 멈추기를 각각 읽는다")
    void readsEachShape() {
        assertThat(MidTurnVerdict.parse("{\"intent\":\"steer\",\"ambiguous\":false,\"stop\":null,\"followUp\":false}", CARDS).action())
            .isEqualTo(Action.STEER);
        assertThat(MidTurnVerdict.parse("{\"intent\":\"new\",\"ambiguous\":false,\"stop\":null,\"followUp\":false}", CARDS).action())
            .isEqualTo(Action.LATER);
        MidTurnVerdict answer = MidTurnVerdict.parse("{\"intent\":\"stop\",\"ambiguous\":false,\"stop\":{\"target\":\"answer\"},\"followUp\":true}", CARDS);
        assertThat(answer.action()).isEqualTo(Action.STOP_ANSWER);
        assertThat(answer.followUp()).isTrue();
        MidTurnVerdict work = MidTurnVerdict.parse("{\"intent\":\"stop\",\"ambiguous\":false,\"stop\":{\"target\":\"work\",\"card\":\"work:12\"},\"followUp\":false}", CARDS);
        assertThat(work.action()).isEqualTo(Action.STOP_WORK);
        assertThat(work.card()).isEqualTo("work:12");
        assertThat(work.failure()).isNull();
    }


    @Test
    @DisplayName("모델이 애매하다고 하거나 멈출 대상을 고르지 못하면 도는 답에 넣는다")
    void ambiguousGoesToSteer() {
        assertThat(MidTurnVerdict.parse("{\"intent\":\"stop\",\"ambiguous\":true,\"stop\":{\"target\":\"answer\"},\"followUp\":false}", CARDS).action())
            .isEqualTo(Action.STEER);
        assertThat(MidTurnVerdict.parse("{\"intent\":\"stop\",\"ambiguous\":false,\"stop\":null,\"followUp\":false}", CARDS).action())
            .isEqualTo(Action.STEER);
    }


    @Test
    @DisplayName("보낸 목록에 없는 카드를 고르면 목록 밖 카드로 적고 도는 답에 넣는다")
    void unlistedCardGoesToSteer() {
        MidTurnVerdict verdict = MidTurnVerdict.parse(
            "{\"intent\":\"stop\",\"ambiguous\":false,\"stop\":{\"target\":\"work\",\"card\":\"work:99\"},\"followUp\":false}", CARDS);

        assertThat(verdict.action()).isEqualTo(Action.STEER);
        assertThat(verdict.failure()).isEqualTo("CARD_NOT_LISTED");
    }


    @Test
    @DisplayName("JSON 이 아니거나 세 값 밖이면 판단 실패로 보고 도는 답에 넣는다")
    void invalidOutputFails() {
        for (String output : new String[] {null, "멈추세요", "{\"intent\":\"pause\"}", "[1,2]"}) {
            MidTurnVerdict verdict = MidTurnVerdict.parse(output, CARDS);
            assertThat(verdict.failure()).as(String.valueOf(output)).isEqualTo("INVALID_OUTPUT");
            assertThat(verdict.action()).isEqualTo(Action.STEER);
        }
    }


    @Test
    @DisplayName("중지 판단의 애매 여부나 이어서 할 요청이 빠졌거나 참거짓 값이 아니면 멈추지 않고 판단 실패로 도는 답에 넣는다")
    void stopWithoutBooleansFails() {
        for (String output : new String[] {
            "{\"intent\":\"stop\",\"stop\":{\"target\":\"answer\"},\"ambiguous\":null,\"followUp\":null}",
            "{\"intent\":\"stop\",\"stop\":{\"target\":\"answer\"},\"followUp\":false}",
            "{\"intent\":\"stop\",\"stop\":{\"target\":\"answer\"},\"ambiguous\":false,\"followUp\":\"false\"}"}) {
            MidTurnVerdict verdict = MidTurnVerdict.parse(output, CARDS);
            assertThat(verdict.failure()).as(output).isEqualTo("INVALID_OUTPUT");
            assertThat(verdict.action()).as(output).isEqualTo(Action.STEER);
        }
    }


    @Test
    @DisplayName("답 앞뒤에 글이나 코드 울타리가 붙어도 가장 바깥 JSON 객체 하나를 읽는다")
    void readsFencedJson() {
        assertThat(MidTurnVerdict.parse("```json\n{\"intent\":\"new\"}\n```", CARDS).action()).isEqualTo(Action.LATER);
    }
}
