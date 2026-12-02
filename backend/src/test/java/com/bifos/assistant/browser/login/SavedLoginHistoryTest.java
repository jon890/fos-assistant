package com.bifos.assistant.browser.login;

import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.browser.login.domain.SavedLoginHistory;
import com.bifos.assistant.browser.login.domain.type.SavedLoginEvent;
import com.bifos.assistant.browser.login.domain.type.SavedLoginReason;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 사용 기록 JSON 의 묶기와 자르기다(docs/features/browser/in-chat-login/design.md 의 「PR2 사용 기록」). */
class SavedLoginHistoryTest {

    private static final Instant NOW = Instant.parse("2026-12-01T10:00:00Z");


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
    @DisplayName("90일이 지난 항목과 1시간이 지난 시도 시각은 더할 때와 정리할 때 빠진다")
    void prunesOldEntries() {
        SavedLoginHistory history = SavedLoginHistory.parse("{\"days\":[],\"attempts\":[\""
            + NOW.minus(Duration.ofHours(2)) + "\",\"" + NOW.minusSeconds(60) + "\"]}")
            .add(SavedLoginEvent.SAVED, null, NOW.minus(Duration.ofDays(100)));

        SavedLoginHistory later = history.add(SavedLoginEvent.USED, null, NOW);

        assertThat(later.days()).extracting(SavedLoginHistory.Day::kind).containsExactly(SavedLoginEvent.USED);
        assertThat(later.toJson()).contains(NOW.minusSeconds(60).toString())
            .doesNotContain(NOW.minus(Duration.ofHours(2)).toString());
        assertThat(later.pruned(NOW.plus(Duration.ofHours(2))).toJson()).contains("\"attempts\":[]");
        assertThat(history.pruned(NOW.plus(Duration.ofDays(91))).isEmpty()).isTrue();
    }


    @Test
    @DisplayName("JSON 으로 쓰고 읽으면 같은 기록이고, 까닭은 소문자 코드로 남으며 읽지 못하는 글은 빈 기록이다")
    void roundTripsJson() {
        SavedLoginHistory history = SavedLoginHistory.parse("{\"days\":[],\"attempts\":[\"" + NOW + "\"]}")
            .add(SavedLoginEvent.FAILED, SavedLoginReason.WRONG_PASSWORD, NOW);

        String json = history.toJson();

        assertThat(json).contains("\"wrong_password\"").contains("\"days\"").contains("\"attempts\"");
        assertThat(SavedLoginHistory.parse(json).days()).isEqualTo(history.days());
        assertThat(SavedLoginHistory.parse(json).toJson()).isEqualTo(json);
        assertThat(SavedLoginHistory.parse("not json").isEmpty()).isTrue();
        assertThat(SavedLoginHistory.parse(null).isEmpty()).isTrue();
        assertThat(SavedLoginHistory.parse("{\"days\":[{\"day\":\"2026-12-01\",\"kind\":\"UNKNOWN\",\"count\":1,"
            + "\"lastAt\":\"2026-12-01T10:00:00Z\"}]}").isEmpty()).isTrue();
    }


    @Test
    @DisplayName("꺼내기 항목은 JSON 으로 오가고, 결과가 같은 항목에 붙으며, 90일 정리에서 빠지지 않고, 있으면 기록이 비지 않는다")
    void accessesRoundTripAndSurvivePruning() {
        SavedLoginHistory history = SavedLoginHistory.empty()
            .access(new SavedLoginHistory.Access("a-1", NOW, "relogin", List.of("username", "password"), 42L, null, null))
            .access(new SavedLoginHistory.Access("a-2", NOW, "owner_view", List.of("username"), null, null, null))
            .settle("a-1", "ok", NOW.plusSeconds(1));

        SavedLoginHistory read = SavedLoginHistory.parse(history.toJson()).pruned(NOW.plus(Duration.ofDays(200)));

        assertThat(read.isEmpty()).isFalse();
        assertThat(read.accesses()).satisfiesExactly(
            access -> {
                assertThat(access.id()).isEqualTo("a-1");
                assertThat(access.fields()).containsExactly("username", "password");
                assertThat(access.execution()).isEqualTo(42L);
                assertThat(access.result()).isEqualTo("ok");
                assertThat(access.resultAt()).isEqualTo(NOW.plusSeconds(1));
            },
            access -> {
                assertThat(access.purpose()).isEqualTo("owner_view");
                assertThat(access.result()).isNull();
            });
    }
}
