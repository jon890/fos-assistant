package com.bifos.assistant.connector.offer.domain;

import com.bifos.assistant.connector.offer.domain.LastChoice.Candidate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * 사람이 고른 예매 회차와 새 카드의 회차를 견주는 규칙이다. 비서가 나눠 적은 칸의 낱말만 견주고, 글에서 극장이나 시각, 상영관을 뽑지 않는다.
 * 단추 글의 낱말이 모두 들어 있고 더 있으면 상영관까지 더 적은 같은 회차로 본다.
 *
 * @param shown 사람에게 보일 영화 이름과 회차
 */
public record Showtime(String title, String slotGroup, String slotLabel, String shown) {


    /** "14 : 30" 과 "14 시" 안의 빈칸이다. "2 시사회" 처럼 다른 말의 앞이나 "14:30 : 2관" 처럼 두 자리 분이 아닌 숫자의 앞은 아니다. */
    private static final Pattern SPACED_TIME = Pattern.compile("(?<=\\d)\\s+(?=:\\s{0,9}\\d\\d(?![\\p{L}\\d])|시(?!\\p{L}))|(?<=\\d\\s{0,9}:)\\s+(?=\\d\\d(?![\\p{L}\\d]))");

    /** 예매가 아니거나 비서가 두 칸 가운데 하나라도 넣지 않은 후보면 비어 있다. */
    public static Optional<Showtime> of(Candidate row) {
        return row.namedShowtime().map(shown -> new Showtime(row.title(), row.slotGroup(), row.slotLabel(), shown));
    }


    /** 다른 일에서 고른 회차를 이 예매의 것으로 볼 만큼 영화가 같은가. 비서가 영화 이름을 적지 않았으면 알 수 없어 아니라고 본다. */
    public boolean sameNamedMovie(Showtime other) {
        return !movie(slotLabel).isEmpty() && sameMovie(other);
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


    /** 고른 회차와 묶음과 영화가 같고, 고른 단추 글의 낱말이 모두 있고 처음 나오는 시각이 같은가. 고를 때 없던 상영관이 더해진 것은 같은 회차다. */
    private boolean covers(Showtime chosen) {
        return samePlaceAndMovie(chosen) && words(slotLabel).containsAll(words(chosen.slotLabel)) && sameNumbers(slotLabel, chosen.slotLabel)
            && firstTime(slotLabel).equals(firstTime(chosen.slotLabel));
    }


    /**
     * 승인할 회차가 고른 회차 그대로인가. {@link #covers} 보다 엄격하게, 단추 글이 고른 단추 글의 낱말로 차례대로 시작할 때만 그렇다고 본다. "12:10 (11:50 변경)" 처럼 고른 시각을
     * 까닭으로 적은 다른 회차를 놓치지 않는다. "11:50 → 12:10" 처럼 뒤에 시각이 더 붙어도 다른 회차로 본다. 차례만 바뀐 같은 회차에 알림이 보이는 것은 해가 없다.
     */
    public boolean keeps(Showtime chosen) {
        var mine = bare(slotLabel).toList();
        var picked = bare(chosen.slotLabel).toList();
        return samePlaceAndMovie(chosen) && mine.size() >= picked.size() && mine.subList(0, picked.size()).equals(picked)
            && mine.stream().skip(picked.size()).noneMatch(ShowtimeName::timed);
    }


    private boolean samePlaceAndMovie(Showtime other) {
        return words(slotGroup).equals(words(other.slotGroup)) && sameNumbers(slotGroup, other.slotGroup) && sameMovie(other);
    }


    private boolean narrows(Showtime chosen) {
        return covers(chosen) && !chosen.covers(this);
    }


    /** 이름에 시각이나 상영관을 적은 방식만 달라도 다른 영화로 보지 않게, 되풀이한 회차 글을 뺀 이름으로 견준다. 고를 때 상영관을 몰랐으면 두 회차의 단추 글이 달라 같은 단추 글로도 빼 본다. */
    private boolean sameMovie(Showtime other) {
        return movie(slotLabel).equals(other.movie(other.slotLabel))
            || Stream.of(slotLabel, other.slotLabel).anyMatch(label -> movie(label).equals(other.movie(label)));
    }


    private List<String> movie(String label) {
        return bare(ShowtimeName.withoutShowtime(title, slotGroup, label)).toList();
    }


    /**
     * 두 글에 함께 있는 말마다 처음 붙은 숫자가 같은가. 낱말만 모아 견주면 "12 월 1 일" 과 "1 월 12 일" 이 같아진다. 뒤에 상영 시간이나 끝나는 시각의 숫자가 더 있어도 되고, 한쪽 말에
     * 숫자가 붙지 않았으면 차례만 바뀐 것으로 본다.
     */
    private static boolean sameNumbers(String one, String other) {
        var numbers = numbers(other);
        return numbers(one).entrySet().stream().allMatch(row -> numbers.getOrDefault(row.getKey(), row.getValue()).equals(row.getValue()));
    }


    /** 띄어 쓴 숫자를 바로 뒤의 말로 찾는다. 같은 말이 여러 번 나오면 처음 것이다. "12 월 1 일" 이면 월은 12, 일은 1 이다. "12 / 1" 의 1 처럼 뒤에 말이 없는 숫자는 빈 글로 찾는다. */
    private static Map<String, String> numbers(String value) {
        var found = new HashMap<String, String>();
        var words = bare(value).toList();
        for (int i = 0; i < words.size(); i++) {
            if (words.get(i).codePoints().allMatch(Character::isDigit)) {
                found.putIfAbsent(i + 1 < words.size() ? words.get(i + 1) : "", words.get(i));
            }
        }
        return found;
    }


    /** 처음 나오는 시각 모양의 낱말이다. "14:30 ~ 16:40" 은 16:40 회차가 아니다. */
    private static Optional<String> firstTime(String value) {
        return bare(value).filter(ShowtimeName::timed).findFirst();
    }


    private static Set<String> words(String value) {
        return bare(value).collect(Collectors.toSet());
    }


    /** 이름과 회차 사이의 줄표처럼 글자와 숫자가 없는 낱말은 견주지 않는다. "14 : 30" 과 "14 시" 처럼 띄어 쓴 시각은 한 낱말로 붙인다. */
    private static Stream<String> bare(String value) {
        return ShowtimeName.bareWords(SPACED_TIME.matcher(value).replaceAll("")).stream().filter(word -> word.codePoints().anyMatch(Character::isLetterOrDigit));
    }
}
