package com.bifos.assistant.connector.offer.domain;

import com.bifos.assistant.connector.offer.domain.LastChoice.Candidate;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 사람이 고른 예매 회차와 새 카드의 회차를 견주는 규칙이다. 비서가 나눠 적은 칸의 낱말만 견주고, 글에서 극장이나 시각, 상영관을 뽑지 않는다.
 * 단추 글의 낱말이 모두 들어 있고 더 있으면 상영관까지 더 적은 같은 회차로 본다.
 *
 * @param shown 사람에게 보일 영화 이름과 회차
 */
public record Showtime(String title, String slotGroup, String slotLabel, String shown) {
    /** 예매가 아니거나 비서가 두 칸 가운데 하나라도 넣지 않은 후보면 비어 있다. */
    public static Optional<Showtime> of(Candidate row) {
        return row.namedShowtime().map(shown -> new Showtime(row.title(), row.slotGroup(), row.slotLabel(), shown));
    }


    /**
     * 새 후보가 이미 고른 회차를 금액 없이 또 고르게 하는가. 상영관 없이 고른 회차에 같은 시각의 상영관이 둘 이상이면 어느 상영관인지 아직 고르지 않은 것이라 한 번 더 고르게
     * 한다. 매진된 상영관도 센다.
     *
     * @param earlier 고른 카드보다 앞선 카드에서 고른 회차. 그 회차의 상영관을 이미 한 번 더 골랐으면 다시 묻지 않는다. 없으면 null
     */
    public static boolean asksAgain(List<Candidate> rows, Candidate picked, Showtime earlier) {
        var chosen = of(picked).orElseThrow(IllegalArgumentException::new);
        var again = rows.stream().filter(row -> row.available() && !row.priced() && row.store().equals(picked.store()))
            .flatMap(row -> of(row).stream()).filter(row -> row.covers(chosen) || chosen.covers(row)).toList();
        if (again.isEmpty()) {
            return false;
        }
        boolean settled = earlier != null && chosen.narrows(earlier);
        return settled || !again.stream().allMatch(row -> row.narrows(chosen))
            || rows.stream().flatMap(row -> of(row).stream()).filter(row -> row.covers(chosen)).map(row -> words(row.slotLabel())).distinct().count() < 2;
    }


    /** 고른 회차와 묶음과 영화가 같고, 고른 단추 글의 낱말이 모두 있는가. 고를 때 없던 상영관이 더해진 것은 같은 회차다. */
    public boolean covers(Showtime chosen) {
        return words(slotGroup).equals(words(chosen.slotGroup)) && movie(chosen).equals(chosen.movie(this))
            && words(slotLabel).containsAll(words(chosen.slotLabel));
    }


    private boolean narrows(Showtime chosen) {
        return covers(chosen) && !chosen.covers(this);
    }


    /** 후보 이름에서 두 회차의 단추 글과 겹치는 낱말을 뺀다. 묶음의 낱말은 모두 이름에 있을 때만 뺀다. 이름에 시각이나 상영관을 적은 방식만 달라도 다른 영화로 보지 않게 한다. */
    private List<String> movie(Showtime other) {
        var group = words(slotGroup);
        boolean repeated = words(title).containsAll(group);
        return bare(title).filter(word -> !words(slotLabel).contains(word) && !words(other.slotLabel).contains(word) && !(repeated && group.contains(word))).toList();
    }


    private static Set<String> words(String value) {
        return bare(value).collect(Collectors.toSet());
    }


    /** 앞뒤의 괄호와 쉼표를 뺀 낱말이다. 이름과 회차 사이의 줄표처럼 글자와 숫자가 없는 낱말은 버린다. */
    private static Stream<String> bare(String value) {
        return Arrays.stream(value.strip().split("\\s+")).map(word -> word.replaceAll("^[(\\[,·]+|[)\\],·]+$", "")).filter(word -> word.codePoints().anyMatch(Character::isLetterOrDigit));
    }
}
