package com.bifos.assistant.notification;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.notification.domain.NoticeBody;
import com.bifos.assistant.notification.domain.NoticeVoice;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class NoticeBodyTest {

    private static final NoticeBody BRIEFING = NoticeBody.sentence("오늘 아침 브리핑이 도착했어요", "오늘 아침 브리핑 왔어");


    @Test
    @DisplayName("문장 본문은 반말을 고른 사람에게 반말을, 아니면 존댓말을 쓰고 부를 이름을 말투에 맞게 앞에 붙인다")
    void sentenceFollowsVoice() {
        assertThat(BRIEFING.textFor(new NoticeVoice(true, "지수"))).isEqualTo("지수, 오늘 아침 브리핑 왔어");
        assertThat(BRIEFING.textFor(new NoticeVoice(false, "지수"))).isEqualTo("지수님, 오늘 아침 브리핑이 도착했어요");
        assertThat(BRIEFING.textFor(new NoticeVoice(true, null))).isEqualTo("오늘 아침 브리핑 왔어");
        assertThat(BRIEFING.textFor(NoticeVoice.DEFAULT)).as("꺼진 프로필과 읽기 실패는 지금 문구").isEqualTo("오늘 아침 브리핑이 도착했어요");
    }


    @Test
    @DisplayName("이름표, 모델 글, 빈 본문은 말투와 이름이 있어도 그대로 쓰고 호칭만 있는 본문을 만들지 않는다")
    void othersStayAsIs() {
        NoticeVoice voice = new NoticeVoice(true, "지수");

        assertThat(NoticeBody.label("「메모 쓰기」").textFor(voice)).isEqualTo("「메모 쓰기」");
        assertThat(NoticeBody.model("회의 시간을 언제로 할까요?").textFor(voice)).isEqualTo("회의 시간을 언제로 할까요?");
        assertThat(NoticeBody.empty().textFor(voice)).isEmpty();
    }
}
