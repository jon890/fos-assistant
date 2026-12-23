package com.bifos.assistant.notification;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.bifos.assistant.notification.domain.QuietHours;
import com.bifos.assistant.notification.infra.PushSettingsCodec;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

class QuietHoursTest {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");


    @ParameterizedTest(name = "{0} 은 조용한 시간 {1}")
    @CsvSource({
        "2026-12-23T21:59:59, false",
        "2026-12-23T22:00:00, true",
        "2026-12-23T23:59:59, true",
        "2026-12-24T00:00:00, true",
        "2026-12-24T06:59:59, true",
        "2026-12-24T07:00:00, false",
        "2026-12-24T12:00:00, false"})
    @DisplayName("정하지 않은 사람은 밤 10시부터 다음 날 아침 7시 전까지 조용하다. 시작 시각은 들고 끝 시각은 들지 않는다")
    void defaultCrossesMidnight(LocalDateTime local, boolean quiet) {
        assertThat(QuietHours.DEFAULT.quietAt(at(local), SEOUL)).isEqualTo(quiet);
    }


    @ParameterizedTest(name = "{0} 은 조용한 시간 {1}")
    @CsvSource({
        "2026-12-23T12:59:59, false",
        "2026-12-23T13:00:00, true",
        "2026-12-23T14:59:59, true",
        "2026-12-23T15:00:00, false",
        "2026-12-23T23:00:00, false",
        "2026-12-24T03:00:00, false"})
    @DisplayName("오후 1시부터 3시까지처럼 자정을 넘지 않는 시간은 그 사이만 조용하고 밤에는 조용하지 않다")
    void daytimeStaysWithinDay(LocalDateTime local, boolean quiet) {
        assertThat(hours(true, "13:00", "15:00").quietAt(at(local), SEOUL)).isEqualTo(quiet);
    }


    @ParameterizedTest(name = "{0}~{1} 의 {2} 뒤 끝나는 때는 {3}")
    @CsvSource({
        "22:00, 07:00, 2026-12-23T23:00:00, 2026-12-24T07:00:00",
        "22:00, 07:00, 2026-12-24T02:00:00, 2026-12-24T07:00:00",
        "13:00, 15:00, 2026-12-23T13:00:00, 2026-12-23T15:00:00",
        "22:00, 00:00, 2026-12-23T23:00:00, 2026-12-24T00:00:00",
        "00:00, 07:00, 2026-12-24T00:00:00, 2026-12-24T07:00:00",
        "22:00, 07:00, 2026-12-23T12:00:00, 2026-12-23T12:00:00"})
    @DisplayName("끝나는 때는 자정을 넘기 전이면 다음 날, 넘은 뒤면 같은 날의 끝 시각이고 조용한 시간이 아니면 지금이다")
    void endAfterPicksTheRightDay(String start, String end, LocalDateTime now, LocalDateTime expected) {
        assertThat(hours(true, start, end).endAfter(at(now), SEOUL)).isEqualTo(at(expected));
    }


    @Test
    @DisplayName("끄면 어느 시각도 조용하지 않고 정해 둔 시각은 남는다")
    void disabledIsNeverQuiet() {
        QuietHours off = hours(false, "22:00", "07:00");
        Instant night = at(LocalDateTime.parse("2026-12-23T23:00:00"));

        assertThat(off.quietAt(night, SEOUL)).isFalse();
        assertThat(off.endAfter(night, SEOUL)).isEqualTo(night);
        assertThat(PushSettingsCodec.decode(PushSettingsCodec.encode(off))).isEqualTo(off);
    }


    @Test
    @DisplayName("켜면서 시작과 끝을 같게 두면 0시간인지 24시간인지 알 수 없어 받지 않고, 꺼 둔 때는 받는다")
    void equalTimesOnlyWhenDisabled() {
        assertThatThrownBy(() -> hours(true, "22:00", "22:00")).isInstanceOf(IllegalArgumentException.class);
        assertThat(hours(false, "22:00", "22:00").quietAt(at(LocalDateTime.parse("2026-12-23T22:00:00")), SEOUL)).isFalse();
    }


    @ParameterizedTest
    @ValueSource(strings = {"", "null", "{", "{\"version\":2}", "{\"version\":1}", "{\"version\":1,\"quiet\":{\"enabled\":true,\"start\":\"9시\",\"end\":\"07:00\"}}"})
    @DisplayName("저장한 글이 없거나 읽지 못하면 처음 값인 켜짐, 밤 10시부터 아침 7시까지를 쓴다")
    void unreadableSettingsFallBackToDefault(String stored) {
        assertThat(PushSettingsCodec.decode(stored)).isEqualTo(QuietHours.DEFAULT);
    }


    private static QuietHours hours(boolean enabled, String start, String end) {
        return new QuietHours(enabled, LocalTime.parse(start), LocalTime.parse(end));
    }


    private static Instant at(LocalDateTime local) {
        return local.atZone(SEOUL).toInstant();
    }
}
