package com.bifos.assistant.browser.login;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.application.dto.SavedLoginList;
import com.bifos.assistant.browser.login.domain.SavedLoginHistory;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Set;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 사용 기록 JSON 의 묶기와 자르기다(docs/features/browser/in-chat-login/design.md 의 「PR2 사용 기록」). */
class SavedLoginHistoryTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");


    @Test
    @DisplayName("사이트 차단 기록은 90일이 지난 뒤에도 당시 사유와 횟수가 목록에 보인다")
    void preservesLegacyBlockedHistory() {
        SavedLoginHistory history = SavedLoginHistory.parse("""
            {"days":[{"day":"2026-12-01","kind":"BLOCKED","result":"site_blocked","count":2,"lastAt":"2026-12-01T10:00:00Z"}]}
            """);

        assertThat(SavedLoginList.History.of(history, NOW.plus(Duration.ofDays(120)))).containsExactly(
            new SavedLoginList.History(LocalDate.parse("2026-12-01"), "BLOCKED", "site_blocked", 2, NOW));
    }


    @Test
    @DisplayName("한 일은 저장한 비밀번호를 24시간 안에 세 번까지 넣고, 다른 일은 따로 센다")
    void countsAttemptsPerWork() {
        SavedLoginHistory history = SavedLoginHistory.empty().attemptOf("turn:1", NOW).attemptOf("turn:1", NOW.plus(Duration.ofHours(2)))
            .attemptOf("turn:1", NOW.plus(Duration.ofHours(4)));
        SavedLoginHistory stored = SavedLoginHistory.parse(history.toJson());

        assertThat(stored.allows("turn:1", NOW.plus(Duration.ofHours(5)))).isFalse();
        assertThat(stored.attemptsLeft("turn:2", NOW.plus(Duration.ofHours(5)))).isEqualTo(3);
        assertThat(stored.allows("turn:1", NOW.plus(Duration.ofHours(25)))).isTrue();
    }


    @Test
    @DisplayName("값을 넣지 않고 끝난 시도는 저장했다 읽은 뒤에도 되돌린다")
    void undoesAttempt() {
        Instant at = NOW.plusNanos(123_456_789);
        SavedLoginHistory stored = SavedLoginHistory.parse(SavedLoginHistory.empty().attemptOf("turn:1", at).toJson());

        assertThat(stored.withoutAttempt("turn:1", at).attemptsLeft("turn:1", at)).isEqualTo(3);
    }


    @Test
    @DisplayName("로그인을 마친 뒤 풀리면 같은 일에서 한 번만 더 넣는다")
    void allowsOneMoreAfterSignIn() {
        SavedLoginHistory done = SavedLoginHistory.parse(SavedLoginHistory.empty().attemptOf("turn:1", NOW).signedIn("turn:1").toJson());

        assertThat(done.attemptsLeft("turn:1", NOW)).isEqualTo(1);
        assertThat(done.attemptOf("turn:1", NOW).signedIn("turn:1").allows("turn:1", NOW)).isFalse();
    }


    @Test
    @DisplayName("같은 날 같은 종류와 까닭의 사건은 한 항목의 수로 묶고, 까닭이 다르면 따로 둔다")
    void groupsByDayKindAndReason() {
        SavedLoginHistory history = SavedLoginHistory.empty()
            .add(SavedLoginEvent.BLOCKED, SavedLoginReason.NOT_LOGIN_PAGE, NOW)
            .add(SavedLoginEvent.BLOCKED, SavedLoginReason.NOT_LOGIN_PAGE, NOW.plusSeconds(60))
            .add(SavedLoginEvent.BLOCKED, SavedLoginReason.UNRELATED_RUN, NOW.plusSeconds(120))
            .add(SavedLoginEvent.BLOCKED, SavedLoginReason.NOT_LOGIN_PAGE, NOW.plus(Duration.ofDays(1)));

        assertThat(history.days()).hasSize(3);
        assertThat(history.days())
            .filteredOn(day -> day.day().equals(LocalDate.parse("2026-12-01"))
                && day.result() == SavedLoginReason.NOT_LOGIN_PAGE)
            .singleElement()
            .satisfies(day -> {
                assertThat(day.count()).isEqualTo(2);
                assertThat(day.lastAt()).isEqualTo(NOW.plusSeconds(60));
            });
    }


    @Test
    @DisplayName("막은 꺼내기가 몰려도 저장과 사용 기록을 밀어내지 않는다")
    void blockedBurstKeepsOtherEntries() {
        SavedLoginHistory history = SavedLoginHistory.empty().add(SavedLoginEvent.SAVED, null, NOW);
        for (int i = 0; i < 500; i++) {
            history = history.add(SavedLoginEvent.BLOCKED, SavedLoginReason.UNRELATED_RUN, NOW.plusSeconds(i));
        }

        assertThat(history.days()).extracting(SavedLoginHistory.Day::kind)
            .containsExactlyInAnyOrder(SavedLoginEvent.SAVED, SavedLoginEvent.BLOCKED);
        assertThat(history.toJson().length()).isLessThan(400);
    }


    @Test
    @DisplayName("1시간이 지난 시도 시각은 더할 때와 정리할 때 빠지고, 날짜별 항목은 90일이 지나도 남는다")
    void prunesOldAttemptsAndKeepsDays() {
        SavedLoginHistory history = SavedLoginHistory.parse("{\"days\":[],\"siteAttempts\":[{\"site\":\"a.example\",\"at\":\""
            + NOW.minus(Duration.ofHours(2)) + "\"},{\"site\":\"a.example\",\"at\":\"" + NOW.minusSeconds(60) + "\"}]}")
            .add(SavedLoginEvent.SAVED, null, NOW.minus(Duration.ofDays(100)));

        SavedLoginHistory later = history.add(SavedLoginEvent.USED, null, NOW);

        assertThat(later.days()).extracting(SavedLoginHistory.Day::kind).containsExactly(SavedLoginEvent.USED, SavedLoginEvent.SAVED);
        assertThat(later.toJson()).contains(NOW.minusSeconds(60).toString())
            .doesNotContain(NOW.minus(Duration.ofHours(2)).toString());
        assertThat(later.pruned(NOW.plus(Duration.ofHours(2))).toJson()).contains("\"siteAttempts\":[]");
        assertThat(history.pruned(NOW.plus(Duration.ofDays(91))).days()).extracting(SavedLoginHistory.Day::kind)
            .containsExactly(SavedLoginEvent.SAVED);
    }


    @Test
    @DisplayName("JSON 으로 쓰고 읽으면 같은 기록이고, 까닭은 소문자 코드로 남으며 읽지 못하는 글은 빈 기록이다")
    void roundTripsJson() {
        SavedLoginHistory history = SavedLoginHistory.empty().attempt("a.example", NOW)
            .add(SavedLoginEvent.FAILED, SavedLoginReason.WRONG_PASSWORD, NOW);

        String json = history.toJson();

        assertThat(json).contains("\"wrong_password\"").contains("\"days\"").contains("\"siteAttempts\"");
        assertThat(SavedLoginHistory.parse(json).days()).isEqualTo(history.days());
        assertThat(SavedLoginHistory.parse(json).toJson()).isEqualTo(json);
        assertThat(SavedLoginHistory.parse("not json").isEmpty()).isTrue();
        assertThat(SavedLoginHistory.parse(null).isEmpty()).isTrue();
        assertThat(SavedLoginHistory.parse("{\"days\":[{\"day\":\"2026-12-01\",\"kind\":\"UNKNOWN\",\"count\":1,"
            + "\"lastAt\":\"2026-12-01T10:00:00Z\"}]}").isEmpty()).isTrue();
    }


    @Test
    @DisplayName("여러 사이트에 쓰는 줄의 시도는 사이트마다 따로 세고, 저장했다 읽어도 남으며, 1시간이 지나면 빠진다")
    void countsAttemptsPerSite() {
        SavedLoginHistory history = SavedLoginHistory.parse(SavedLoginHistory.empty().attempt("a.example", NOW).attempt("a.example", NOW).attempt("b.example", NOW).toJson());

        assertThat(history.recentAttempts("a.example", NOW)).isEqualTo(2);
        assertThat(history.recentAttempts("b.example", NOW)).isEqualTo(1);
        assertThat(history.recentAttempts("c.example", NOW)).isZero();
        assertThat(history.recentAttempts("a.example", NOW.plus(Duration.ofMinutes(61)))).isZero();
        assertThat(history.pruned(NOW.plus(Duration.ofMinutes(61))).isEmpty()).isTrue();
    }


    @Test
    @DisplayName("사용자가 직접 고친 칸은 고친 때나 그 전에 받은 값과 견줄 때만 나오고, 저장했다 읽어도 남으며, 1시간이 지나면 빠진다")
    void remembersEditedFields() {
        SavedLoginHistory history = SavedLoginHistory.parse(SavedLoginHistory.empty().edited(Set.of("phone"), NOW).toJson());

        assertThat(history.editedSince(NOW.minusSeconds(1))).containsExactly("phone");
        assertThat(history.editedSince(NOW)).containsExactly("phone");
        assertThat(history.editedSince(NOW.plusSeconds(1))).isEmpty();
        assertThat(history.pruned(NOW.plus(Duration.ofMinutes(61))).isEmpty()).isTrue();
    }


    @Test
    @DisplayName("사람이 할 단계가 나왔다는 표시는 JSON 으로 저장했다 읽어도 남고, 다른 사건이나 시도로 지워지지 않으며, 사람 없이 로그인했을 때만 꺼진다")
    void needsPersonStaysUntilSignedInAlone() {
        SavedLoginHistory asked = SavedLoginHistory.parse(SavedLoginHistory.empty().needsPerson(true).toJson());

        assertThat(asked.needsPerson()).isTrue();
        assertThat(asked.isEmpty()).isFalse();
        assertThat(asked.add(SavedLoginEvent.REPLACED, null, NOW).attemptOf("turn:1", NOW).signedIn("turn:1").needsPerson()).isTrue();
        assertThat(asked.needsPerson(false).needsPerson()).isFalse();
        assertThat(SavedLoginHistory.parse("{\"days\":[]}").needsPerson()).as("표시가 없던 기록").isFalse();
    }
}
