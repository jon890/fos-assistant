package com.bifos.assistant.connector.offer.domain;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.connector.offer.domain.LastChoice.Candidate;
import com.bifos.assistant.connector.offer.domain.LastChoice.Listing;
import com.bifos.assistant.connector.offer.domain.LastChoice.Selection;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

/** docs/features/connectors/purchase-flow/design.md 의 「고른 회차와 새 후보의 경우」 표를 칸마다 고정한다. */
class ShowtimeTest {
    private static final String GROUP = "극장 A, 화요일";


    private static Candidate row(String title, String group, String label, Long price, boolean available) {
        return new Candidate(label + price, title, "극장 A", "https://example.com/a", null, null, price, null, true, null, null, null, available, List.of(), group, label, null);
    }


    /** {@code 14:30 2관} 은 금액 없는 후보, 뒤의 {@code !} 는 매진, {@code =} 는 금액을 읽은 후보다. */
    private static Candidate row(String text) {
        String label = text.replaceAll("[!=]", "");
        return row("합성 영화 " + label, GROUP, label, text.contains("=") ? 12000L : null, !text.contains("!"));
    }


    @ParameterizedTest(name = "{0} 을 고르고 {1} 이면 거절={2}")
    @CsvSource(delimiter = '|', value = {
        // 상영관 없이 골랐다
        "14 시 30 분|상영 120 분, 14 시 30 분|true",
        "14 : 30|14 시 30 분|true",
        "14 시 5 분|14:05|true",
        "14 시 30 분|14 시 10 분 ~ 14 시 30 분|false",
        "14 시 30 분|상영 30 분, 14 시 10 분|false",
        "14:30|14:30|true",
        "14:30|14:30 2관|true",
        "14:30|14:30 2관;14:30 3관|false",
        "14:30|14:30 2관!;14:30 3관|false",
        "14:30|14:30!;14:30 3관|false",
        "14:30|14:30 2관=;14:30 3관|false",
        "14:30|14:30;14:30 2관;14:30 3관|true",
        "14:30|14:30 2관;16:00 3관|true",
        "14:30|14:30 2관!;14:30 3관!;16:00|false",
        "14:30|16:00|false",
        "14:30|14:30=|false",
        "14:30|14:30 2관=;14:30 3관=|false",
        // 상영관까지 골랐다
        "14:30 2관|14:30 2관|true",
        "14:30 2관|14:30|true",
        "14:30 2관|2관 (14:30) IMAX|true",
        "14:30 2관|14:30 2관;14:30 3관|true",
        "14:30 2관|14:30 2관!;14:30 3관|false",
        "14:30 2관|14:30 3관|false",
        "14:30 2관|16:00 2관|false",
        "14:30 2관|14:30 2관=|false"})
    @DisplayName("고른 회차를 금액 없이 또 보고하면 거절하고, 상영관 없이 고른 시각에 상영관이 여럿이거나 고른 회차가 매진이면 다시 고르게 한다")
    void asksAgainOnlyForUndecidedHall(String picked, String rows, boolean refused) {
        assertThat(Showtime.asksAgain(Arrays.stream(rows.split(";")).map(ShowtimeTest::row).toList(), row(picked), null)).isEqualTo(refused);
    }


    @Test
    @DisplayName("상영관을 한 번 더 고른 뒤에는 낱말이 더 붙은 후보가 여럿이어도 같은 회차를 또 고르게 하지 않는다")
    void neverNarrowsTwice() {
        var rows = List.of(row("14:30 2관 일반"), row("14:30 2관 특별"));
        var earlier = Showtime.of(row("14:30")).orElseThrow();
        assertThat(Showtime.asksAgain(rows, row("14:30 2관"), earlier)).isTrue();
        // 기한이 지나 다시 찾은 카드에서 같은 회차를 또 골랐으면 상영관은 아직 고르지 않았다
        assertThat(Showtime.asksAgain(List.of(row("14:30 2관"), row("14:30 3관")), row("14:30"), earlier)).isFalse();
    }


    @Test
    @DisplayName("극장이나 영화가 다른 후보는 고른 회차를 또 묻는 것으로 보지 않는다")
    void separatesOtherPlaceAndMovie() {
        var picked = row("14:30");
        assertThat(Showtime.asksAgain(List.of(row("합성 영화", "극장 B, 화요일", "14:30", null, true)), picked, null)).isFalse();
        assertThat(Showtime.asksAgain(List.of(row("다른 영화", GROUP, "14:30", null, true)), picked, null)).isFalse();
        // 같은 시각이라도 영화가 다른 상영관은 세지 않는다
        assertThat(Showtime.asksAgain(List.of(row("14:30 2관"), row("다른 영화", GROUP, "14:30 3관", null, true)), picked, null)).isTrue();
    }


    @ParameterizedTest(name = "{0} 을 고르고 {1} · {2} {3} 이면 알림={4}")
    @CsvSource(delimiter = '|', value = {
        "14:30|합성 영화|극장 A, 화요일|14:30|false",
        "14:30|합성 영화 14:30 2관|극장 A 화요일|14:30 2관|false",
        "14:30|합성 영화 (극장 A 화요일 14:30)|극장 A,  화요일|14:30 2관|false",
        "14:30|합성 영화|극장 A, 화요일|16:00|true",
        "11:50|합성 영화|극장 A, 화요일|11:50|false",
        "11:50|합성 영화|극장 A, 화요일|12:10|true",
        "11:50|합성 영화|극장 A, 화요일|12:10 (11:50 변경)|true",
        "11:50|합성 영화|극장 A, 화요일|12:10 (기존 11:50)|true",
        "11:50|합성 영화|극장 A, 화요일|12:10 (11:50에서 변경)|true",
        "11:50|합성 영화|극장 A, 화요일|11:50 → 12:10|true",
        "11:50|합성 영화|극장 A, 화요일|11:50 (12:10으로 변경)|true",
        "11:50|합성 영화|극장 A, 화요일|11:50 (12 시와 교체)|true",
        "11:50|합성 영화|극장 A, 화요일|11:50 (12 시로만 변경)|true",
        "11:50|합성 영화|극장 A, 화요일|11:50 (12 시로 변경)|true",
        "11:50|합성 영화|극장 A, 화요일|11:50 (12 : 10으로 변경)|true",
        "11:50|합성 영화|극장 A, 화요일|11:50 (12 시 10 분으로 변경)|true",
        "11:50|합성 영화|극장 A, 화요일|11:50 2 시사회|false",
        "14 : 30|합성 영화|극장 A, 화요일|14 시 30 분|false",
        "11:50|합성 영화|극장 A, 화요일|11:50 매진, 12:10|true",
        "14:30|합성 영화|극장 A, 화요일|14:30 ~ 16:40|true",
        "14:30 2관|합성 영화|극장 A, 화요일|14:30 2관 IMAX|false",
        "14:30|합성 영화|극장 A, 화요일|2관 14:30|true",
        "14:30 2관|합성 영화|극장 A, 화요일|14:30 2관|false",
        "14:30 2관|합성 영화 - 14:30 2관|극장 A, 화요일|14:30 2관|false",
        "14:30 2관|합성 영화|극장 A, 화요일|14:30 3관|true",
        "14:30 2관|합성 영화|극장 A, 화요일|14:30|true",
        "14:30 2관|합성 영화|극장 A, 화요일|16:00 2관|true",
        "14:30 2관|합성 영화|극장 A, 수요일|14:30 2관|true",
        "14:30 2관|합성 영화|극장 B, 화요일|14:30 2관|true",
        "14:30 2관|다른 영화|극장 A, 화요일|14:30 2관|true"})
    @DisplayName("금액이 있는 새 후보의 묶음, 시각, 상영관, 영화가 고른 회차와 다르거나 단추 글이 고른 글로 시작하지 않거나 시각이 더 붙었으면 알리고, 상영관이 정해지기만 했으면 알리지 않는다")
    void tellsMovedShowtime(String picked, String title, String group, String label, boolean told) {
        var now = row(title, group, label, 12000L, true);
        var moved = selected(listing(Showtime.of(row(picked)).orElseThrow(), now), now);
        assertThat(moved.isPresent()).isEqualTo(told);
    }


    @ParameterizedTest(name = "{0} {1} 과 {2} {3} 은 같은 회차={4}")
    @CsvSource(delimiter = '|', value = {
        "극장 A, 12 월 1 일|14:30|극장 A, 1 월 12 일|14:30|false",
        "극장 A, 12 월 1 일|14:30|극장 A 12 월 1 일|14:30|true",
        "극장 A, 12 월 1 일|14:30|12 월 1 일 극장 A|14:30|true",
        "극장 A, 12 / 1|14:30|극장 A, 1 / 12|14:30|false",
        "극장 2 화요일|14:30|화요일, 극장 2|14:30|true",
        "극장 A, 화요일|10 시 20 분|극장 A, 화요일|20 시 10 분|false",
        "극장 A, 화요일|14:30 2관|극장 A, 화요일|2관 14:30|true",
        "극장 A, 화요일|14:30 2 관|극장 A, 화요일|14:30 3 관 2 층|false",
        "극장 A, 화요일|14:30 2 층 3 관|극장 A, 화요일|14:30 3 층 2 관|false",
        "극장 A, 화요일|14:30 2 층 3 관|극장 A, 화요일|3 관 14:30 2 층|true",
        "극장 A, 화요일|14 시 2 관|극장 A, 화요일|2 관 14 시|true",
        "극장 A, 화요일|14:30 2|극장 A, 화요일|14:30 2 IMAX|true",
        "극장 2, 12 월 1 일|14:30|12 월 1 일 극장 2|14:30|true",
        "극장 A, 화요일|14 시 30 분|극장 A, 화요일|14 시 30 분 (120 분)|true",
        "극장 A, 화요일|14 시 30 분|극장 A, 화요일|14 시 30 분 ~ 16 시 40 분|true",
        "극장 A, 화요일|14 시 30 분|극장 A, 화요일|16 시 30 분 2 관|false",
        "극장 A, 화요일|16 시 40 분|극장 A, 화요일|14 시 30 분 ~ 16 시 40 분|false",
        "극장 A, 화요일|16 시 40 분|극장 A, 화요일|16 시 10 분 ~ 18 시 40 분|false",
        "극장 A, 화요일|16:40|극장 A, 화요일|14:30 ~ 16:40|false",
        "극장 A, 화요일|11:50|극장 A, 화요일|12:10 (11:50 변경)|false",
        "극장 A, 화요일|14 : 30|극장 A, 화요일|14:30 ~ 16 : 40|true",
        "극장 A, 화요일|14 : 30|극장 A, 화요일|30 : 14|false"})
    @DisplayName("띄어 쓴 날짜와 시각은 숫자가 붙는 말까지 견줘 다른 회차로 보고, 낱말의 차례만 바꾼 글은 같은 회차로 본다")
    void readsSpacedNumbersWithTheirUnits(String group, String label, String nextGroup, String nextLabel, boolean same) {
        var picked = row("합성 영화", group, label, null, true);
        assertThat(Showtime.asksAgain(List.of(row("합성 영화", nextGroup, nextLabel, null, true)), picked, null)).isEqualTo(same);
        if (!same) {
            var now = row("합성 영화", nextGroup, nextLabel, 12000L, true);
            assertThat(selected(listing(Showtime.of(picked).orElseThrow(), now), now)).isPresent();
        }
    }


    @Test
    @DisplayName("띄어 쓴 고른 시각 뒤에 다른 시각을 이어 적으면 알리고, 상영관이나 상영 시간만 더했으면 알리지 않는다")
    void tellsMovedSpacedTime() {
        for (var texts : List.of(List.of("11 시 50 분", "11 시 50 분 → 12 시 10 분"), List.of("11 : 50", "11 : 50 → 12 : 10"), List.of("11:50", "11:50 → 12 시 10 분"))) {
            assertThat(told(texts.getFirst(), texts.getLast())).as(texts.toString()).isTrue();
        }
        for (var texts : List.of(List.of("11 시 50 분", "11 시 50 분 2 관"), List.of("11 시 50 분", "11 시 50 분 (120 분)"), List.of("11 : 50", "11:50 2관"), List.of("11:50", "11:50 : 2관"), List.of("11:50", "11:50 : 12관"), List.of("11:50", "11:50 2 시사회"))) {
            assertThat(told(texts.getFirst(), texts.getLast())).as(texts.toString()).isFalse();
        }
    }


    private static boolean told(String picked, String now) {
        var row = row("합성 영화", GROUP, now, 12000L, true);
        return selected(listing(Showtime.of(row("합성 영화", GROUP, picked, null, true)).orElseThrow(), row), row).isPresent();
    }


    @Test
    @DisplayName("다른 일의 회차는 영화 이름이 같을 때만 같은 예매로 보고, 이름을 적지 않은 두 회차는 같은 영화로 보지 않는다")
    void matchesOtherTaskByMovieName() {
        var picked = Showtime.of(row("14:30")).orElseThrow();
        assertThat(Showtime.of(row("11 시 50 분")).orElseThrow().sameNamedMovie(Showtime.of(row("12 시 10 분")).orElseThrow())).isTrue();
        assertThat(picked.sameNamedMovie(Showtime.of(row("합성 영화", "극장 B, 수요일", "16:00 3관", null, true)).orElseThrow())).isTrue();
        assertThat(picked.sameNamedMovie(Showtime.of(row("다른 영화", GROUP, "14:30", null, true)).orElseThrow())).isFalse();
        var unnamed = Showtime.of(row("14:30", GROUP, "14:30", null, true)).orElseThrow();
        assertThat(unnamed.sameNamedMovie(Showtime.of(row("16:00", GROUP, "16:00", null, true)).orElseThrow())).isFalse();
    }


    @Test
    @DisplayName("금액 없는 카드와 고르기 전의 카드, 앞서 고른 회차가 없거나 예매가 아닌 카드에는 달라졌다고 알리지 않는다")
    void staysQuietWithoutPricedShowtime() {
        var picked = Showtime.of(row("14:30")).orElseThrow();
        var unpriced = row("16:00");
        var priced = row("16:00=");
        var item = row("컵", null, null, 12000L, true);
        assertThat(selected(listing(picked, unpriced), unpriced)).isEmpty();
        assertThat(LastChoice.open(Instant.EPOCH).movedShowtime(listing(picked, priced))).isEmpty();
        assertThat(selected(listing(null, priced), priced)).isEmpty();
        assertThat(selected(listing(picked, item), item)).isEmpty();
        assertThat(Showtime.of(item)).isEmpty();
    }


    @ParameterizedTest(name = "{0} 을 고른 뒤 {1} 을 누르고 승인={2} 이면 다음 카드의 기준은 {3}")
    @CsvSource(delimiter = '|', nullValues = "없음", value = {
        "14:30 2관|없음|false|14:30 2관",
        "14:30 2관|16:00 3관=|false|14:30 2관",
        "14:30 2관|16:00 3관=|true|16:00 3관",
        "14:30 2관|16:00 3관|false|16:00 3관",
        "14:30|14:30 3관|false|14:30 3관",
        "없음|16:00 3관=|false|16:00 3관",
        "없음|없음|false|없음"})
    @DisplayName("금액이 있는 다른 회차를 누르기만 하고 승인하지 않았으면 앞에서 고른 회차를 다음 카드에 물려주고, 승인했거나 금액 없는 회차를 골랐으면 그 회차를 물려준다")
    void keepsEarlierPickUntilApproved(String earlier, String pressed, boolean approved, String next) {
        var before = earlier == null ? null : Showtime.of(row(earlier)).orElseThrow();
        var now = row(pressed == null ? "16:00=" : pressed);
        var listing = listing(before, now);
        var choice = LastChoice.open(Instant.EPOCH.plusSeconds(60));
        if (pressed != null) {
            choice = choice.preview(listing, new Selection(now.id(), List.of(), 2, 0, null), Instant.EPOCH);
        }
        if (approved) {
            choice = approve(choice, listing);
        }
        var last = choice.lastShowtime(listing);
        assertThat(last == null ? null : last.slotLabel()).isEqualTo(next);
    }


    @Test
    @DisplayName("상영관을 숫자로만 적어도 영화 이름의 숫자는 빼지 않아 다른 영화로 본다")
    void keepsNumberInMovieName() {
        var picked = row("영화", GROUP, "14:30 2", null, true);
        var chosen = Showtime.of(picked).orElseThrow();
        var sequel = row("영화 2", GROUP, "14:30 2", 12000L, true);
        assertThat(selected(listing(chosen, sequel), sequel)).isPresent();
        var same = row("영화 14:30", GROUP, "14:30 2", 12000L, true);
        assertThat(selected(listing(chosen, same), same)).isEmpty();
        assertThat(Showtime.asksAgain(List.of(row("영화 2", GROUP, "14:30 2", null, true)), picked, null)).isFalse();
        // 고를 때는 이름에만 있던 상영관이 단추 글로 옮겨 가도 같은 영화다
        var titled = Showtime.of(row("합성 영화 14:30 2관", GROUP, "14:30", null, true)).orElseThrow();
        var hall = row("합성 영화 14:30 2관", GROUP, "14:30 2관", 12000L, true);
        assertThat(selected(listing(titled, hall), hall)).isEmpty();
    }


    private static LastChoice approve(LastChoice choice, Listing listing) {
        var card = new LastChoice.Card(UUID.randomUUID(), "합성카드", "1234");
        var terms = new LastChoice.Terms(0L, 0L, null, false, null, null, true, List.of(card), true, 24000L, 24000L, 2, List.of(), null, null,
            new LastChoice.Preferred(card.id(), 0L, null, false), List.of(new LastChoice.Combination(card.id(), 0L, 0L, 24000L, null)));
        var ready = choice.report(listing, choice.lookupId(), terms, Instant.EPOCH);
        return ready.choose(listing, ready.selection(), "BUY", Instant.EPOCH);
    }


    private static Listing listing(Showtime picked, Candidate row) {
        return new Listing(1L, 2L, 3L, null, null, null, "BUY", null, 2, List.of(row), null, List.of(), null, null, picked);
    }


    private static Optional<Showtime> selected(Listing listing, Candidate row) {
        return LastChoice.open(Instant.EPOCH.plusSeconds(60)).preview(listing, new Selection(row.id(), List.of(), 2, 0, null), Instant.EPOCH).movedShowtime(listing);
    }
}
