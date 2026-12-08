package com.bifos.assistant.memory.userprofile;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.memory.userprofile.domain.UserProfile.Anniversary;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Dates;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.MonthDay;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Place;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Tone;
import com.bifos.assistant.memory.userprofile.domain.UserProfile.Work;
import com.bifos.assistant.memory.userprofile.domain.UserProfileField;
import com.bifos.assistant.memory.userprofile.domain.UserProfileRejectedException;
import com.bifos.assistant.memory.userprofile.domain.UserProfileValues;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class UserProfileValuesTest {

    private static final int YEAR = 2026;


    @Test
    @DisplayName("부를 이름은 앞뒤 공백을 떼고 20자까지 받고, 21자나 줄바꿈은 까닭과 함께 거절한다")
    void nameLimits() {
        assertThat(UserProfileValues.check(UserProfileField.NAME, "  지수 ", YEAR)).isEqualTo("지수");
        assertThat(UserProfileValues.check(UserProfileField.NAME, "가".repeat(20), YEAR)).isEqualTo("가".repeat(20));
        assertRejected(UserProfileField.NAME, "가".repeat(21), "name:NAME_TOO_LONG");
        assertRejected(UserProfileField.NAME, "지\n수", "name:NAME_LINE_BREAK");
        assertThat(UserProfileValues.check(UserProfileField.NAME, "   ", YEAR)).as("빈 글은 칸을 비운다").isNull();
    }


    @Test
    @DisplayName("지역은 30자까지이고 시간대는 IANA 이름만 받는다. 둘 중 하나만 있어도 된다")
    void placeLimits() {
        assertThat(UserProfileValues.check(UserProfileField.PLACE, new Place("서울 마포구", null), YEAR)).isEqualTo(new Place("서울 마포구", null));
        assertThat(UserProfileValues.check(UserProfileField.PLACE, new Place(null, "America/New_York"), YEAR))
            .isEqualTo(new Place(null, "America/New_York"));
        assertRejected(UserProfileField.PLACE, new Place("가".repeat(31), null), "place:REGION_TOO_LONG");
        assertRejected(UserProfileField.PLACE, new Place(null, "Seoul/Mars"), "place:TIMEZONE_UNKNOWN");
    }


    @Test
    @DisplayName("생일은 그 달에 있는 날만 받고 2월 29일은 받는다. 2월 30일은 DATE_INVALID 로 거절한다")
    void birthdayDays() {
        assertThat(UserProfileValues.check(UserProfileField.DATES, new Dates(new MonthDay(2, 29), List.of()), YEAR)).isNotNull();
        assertRejected(UserProfileField.DATES, new Dates(new MonthDay(2, 30), List.of()), "dates:DATE_INVALID");
        assertRejected(UserProfileField.DATES, new Dates(new MonthDay(13, 1), List.of()), "dates:DATE_INVALID");
    }


    @Test
    @DisplayName("기념일은 10개까지, 이름은 15자까지 서로 달라야 하고, 연도는 1900 부터 올해까지다")
    void anniversaryLimits() {
        List<Anniversary> ten = IntStream.range(0, 10).mapToObj(i -> new Anniversary("기념일" + i, 1, 1, null)).toList();
        assertThat(UserProfileValues.check(UserProfileField.DATES, new Dates(null, ten), YEAR)).isNotNull();
        List<Anniversary> eleven = IntStream.range(0, 11).mapToObj(i -> new Anniversary("기념일" + i, 1, 1, null)).toList();
        assertRejected(UserProfileField.DATES, new Dates(null, eleven), "dates:ANNIVERSARY_LIMIT");
        assertRejected(UserProfileField.DATES, new Dates(null, List.of(new Anniversary("가".repeat(16), 1, 1, null))), "dates:ANNIVERSARY_NAME_TOO_LONG");
        assertRejected(UserProfileField.DATES, new Dates(null, List.of(new Anniversary("결혼", 1, 1, null), new Anniversary("결혼", 2, 2, null))),
            "dates:ANNIVERSARY_NAME_DUPLICATE");
        assertRejected(UserProfileField.DATES, new Dates(null, List.of(new Anniversary("결혼", 5, 20, 2027))), "dates:YEAR_INVALID");
        assertRejected(UserProfileField.DATES, new Dates(null, List.of(new Anniversary("결혼", 5, 20, 1899))), "dates:YEAR_INVALID");
    }


    @Test
    @DisplayName("직업과 회사는 각각 40자까지이고, 말투는 둘 다 비면 칸을 비운다")
    void workAndTone() {
        assertThat(UserProfileValues.check(UserProfileField.WORK, new Work("백엔드 개발자", null), YEAR)).isEqualTo(new Work("백엔드 개발자", null));
        assertRejected(UserProfileField.WORK, new Work("가".repeat(41), null), "work:JOB_TOO_LONG");
        assertRejected(UserProfileField.WORK, new Work(null, "가".repeat(41)), "work:COMPANY_TOO_LONG");
        assertThat(UserProfileValues.check(UserProfileField.TONE, new Tone(null, null), YEAR)).isNull();
    }


    private static void assertRejected(UserProfileField field, Object value, String reason) {
        assertThatThrownBy(() -> UserProfileValues.check(field, value, YEAR))
            .isInstanceOf(UserProfileRejectedException.class)
            .satisfies(ex -> assertThat(((UserProfileRejectedException)ex).responseReason()).isEqualTo(reason));
    }
}
