package com.bifos.assistant.context.application;

import com.bifos.assistant.shared.config.ServiceTimeProperties;
import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class TurnDateTest {

    @Test
    @DisplayName("그 시각의 한국 날짜와 요일을 적고, 날짜를 검색하지 말고 이 줄로 답하라고 붙인다")
    void writesSeoulDateAndWeekday() {
        Clock clock = Clock.fixed(Instant.parse("2026-11-18T03:00:00Z"), ZoneOffset.UTC);

        assertThat(new TurnDate(clock, new ServiceTimeProperties("Asia/Seoul")).line()).isEqualTo("오늘은 2026년 11월 18일 수요일이다(한국 시간). " + TurnDate.NO_SEARCH);
        // 상수를 비교에 그대로 쓰므로, 문장이 검색하지 말라는 뜻을 잃지 않았는지 따로 본다.
        assertThat(TurnDate.NO_SEARCH).contains("검색하지 않는다");
    }


    @Test
    @DisplayName("UTC 로는 전날이어도 한국 시간으로 자정을 넘었으면 다음 날을 적는다")
    void usesSeoulDateAcrossMidnight() {
        Clock before = Clock.fixed(Instant.parse("2026-11-18T14:59:59Z"), ZoneOffset.UTC);
        Clock after = Clock.fixed(Instant.parse("2026-11-18T15:00:00Z"), ZoneOffset.UTC);

        assertThat(new TurnDate(before, new ServiceTimeProperties("Asia/Seoul")).line()).contains("11월 18일 수요일");
        assertThat(new TurnDate(after, new ServiceTimeProperties("Asia/Seoul")).line()).contains("11월 19일 목요일");
    }


    @Test
    @DisplayName("지시 끝에 빈 줄을 두고 붙이고 지시가 비었으면 날짜 줄만 돌려준다")
    void appendsAfterBlankLine() {
        Clock clock = Clock.fixed(Instant.parse("2026-11-18T03:00:00Z"), ZoneOffset.UTC);

        assertThat(new TurnDate(clock, new ServiceTimeProperties("Asia/Seoul")).appendTo("앞 지시")).isEqualTo("앞 지시\n\n" + new TurnDate(clock, new ServiceTimeProperties("Asia/Seoul")).line());
        assertThat(new TurnDate(clock, new ServiceTimeProperties("Asia/Seoul")).appendTo(null)).isEqualTo(new TurnDate(clock, new ServiceTimeProperties("Asia/Seoul")).line());
        assertThat(new TurnDate(clock, new ServiceTimeProperties("Asia/Seoul")).appendTo(" ")).isEqualTo(new TurnDate(clock, new ServiceTimeProperties("Asia/Seoul")).line());
    }
}
