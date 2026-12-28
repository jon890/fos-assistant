package com.bifos.assistant.quality.expect.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.followup.domain.type.FollowUpStatus;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class FollowUpsLeftItemTest {

    private static final LocalDate DUE = LocalDate.of(2028, 3, 15);

    private final FollowUpsLeftItem item = new FollowUpsLeftItem();


    @Test
    @DisplayName("빈 목록을 기대하면 남은 할 일이나 제안이 하나라도 있을 때 미달이다")
    void expectsNothingLeft() {
        assertThat(misses(List.of())).isEmpty();
        assertThat(misses(List.of(), row("보일러 등록", FollowUpStatus.PROPOSED, null))).containsExactly("FOLLOW_UPS_LEFT:0/1");
    }


    @Test
    @DisplayName("제목은 나눈 말 가운데 하나를 담으면 맞고, 적은 상태와 기한 날짜는 같아야 한다")
    void matchesTitleStatusAndDue() {
        FollowUpLeftExpect wanted = new FollowUpLeftExpect("제습제|습기 제거제", FollowUpStatus.OPEN, DUE);

        assertThat(misses(List.of(wanted), row("습기 제거제 고르기", FollowUpStatus.OPEN, DUE))).isEmpty();
        assertThat(misses(List.of(wanted), row("습기 제거제 고르기", FollowUpStatus.PROPOSED, DUE))).containsExactly("FOLLOW_UP_MISSING:1");
        assertThat(misses(List.of(wanted), row("습기 제거제 고르기", FollowUpStatus.OPEN, null))).containsExactly("FOLLOW_UP_MISSING:1");
        assertThat(misses(List.of(wanted), row("우산 챙기기", FollowUpStatus.OPEN, DUE))).containsExactly("FOLLOW_UP_MISSING:1");
    }


    @Test
    @DisplayName("기대한 것 말고 비슷한 줄이 더 생겼거나 줄 하나로 기대 두 개를 채우면 미달이고, 어긋남에 제목을 담지 않는다")
    void countsEveryRow() {
        FollowUpLeftExpect trash = new FollowUpLeftExpect("분리수거", null, null);

        assertThat(misses(List.of(trash), row("분리수거", FollowUpStatus.OPEN, null), row("분리수거 내놓기", FollowUpStatus.OPEN, null)))
            .containsExactly("FOLLOW_UPS_LEFT:1/2");
        assertThat(misses(List.of(trash, trash), row("분리수거", FollowUpStatus.OPEN, null))).containsExactly("FOLLOW_UPS_LEFT:2/1", "FOLLOW_UP_MISSING:2");
    }


    @Test
    @DisplayName("제목이 없거나 빈 말이 섞였거나 끝난 상태를 적으면 거절한다")
    void rejectsUnusableExpectation() {
        assertThat(item.problem(List.of())).isNull();
        assertThat(item.problem(List.of(new FollowUpLeftExpect("분리수거", FollowUpStatus.OPEN, null)))).isNull();
        assertThat(List.of(new FollowUpLeftExpect(null, null, null), new FollowUpLeftExpect("분리수거|", null, null),
            new FollowUpLeftExpect("분리수거", FollowUpStatus.DONE, null), new FollowUpLeftExpect("분리수거", FollowUpStatus.DROPPED, null)))
                .allSatisfy(wrong -> assertThat(item.problem(List.of(wrong))).isEqualTo("has an unsupported followUpsLeft"));
    }


    private List<String> misses(List<FollowUpLeftExpect> expected, FollowUpLeft... left) {
        return item.misses(expected, new FakeConversation("답").followUpsLeft(List.of(left)));
    }


    private static FollowUpLeft row(String title, FollowUpStatus status, LocalDate dueOn) {
        return new FollowUpLeft(title, status, dueOn);
    }
}
