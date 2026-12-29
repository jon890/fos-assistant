package com.bifos.assistant.connector.offer.domain;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.regex.MatchResult;
import java.util.regex.Pattern;
import java.util.stream.IntStream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 후보 이름의 끝이나 앞에 되풀이한 회차 글을 빼고 영화 이름만 남긴다. 낱말이 우연히 같은 것은 빼지 않고, 어느 쪽인지 알 수 없으면 이름을 남긴다.
 *
 * <p>웹 {@code showtimes.ts} 와 같은 규칙이라 함께 고치고, {@code test/fixtures/showtime-names.json} 으로 맞춘다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class ShowtimeName {
    private static final Pattern TIME = Pattern.compile("\\d:\\d\\d|\\d시");
    /** 시각 바로 뒤의 조사는 허용하되 "2 시사회"와 "14:30 : 12관"은 붙이지 않는다. */
    private static final String END = "(?=(?:으로|로|에서|에|부터|까지|와|과|랑|하고|보다|이나|나|은|는|이|가|을|를|도|만|의|쯤|께)*(?![\\p{L}\\d]))";
    /** 웹 정규식의 공백과 맞춰 줄바꿈 없는 공백과 전각 공백도 읽는다. */
    private static final String SPACE = "[\\s\\p{Z}\\x{FEFF}]";
    private static final Pattern CLOCK = Pattern.compile("(?<!\\d)(\\d{1,2})%1$s*(?::%1$s*(\\d{2})|시(?:%1$s*(\\d{1,2})%1$s*분)?)".formatted(SPACE) + END);
    /** 영화 이름을 돌려줄 때는 원문을 쓰도록 시각 안의 공백을 간직한 채 낱말을 나눈다. */
    private static final Pattern WORD = Pattern.compile("(?:" + CLOCK.pattern() + "|[^" + SPACE + "])++");
    private static final Pattern NUMBER = Pattern.compile("\\d+");
    /** 시각이나 "2관" 처럼 숫자와 글자가 섞인 낱말이다. */
    private static final Pattern MIXED = Pattern.compile("(?=.*\\d)(?=.*\\D).+");


    /** 시각 모양이 든 낱말인가. */
    static boolean timed(String word) {
        return TIME.matcher(word).find();
    }


    /** 회차 글에 덧붙일 영화 이름이다. 회차 글뿐이거나 회차 글에 이미 든 이름이면 비어 있다. */
    static String of(String title, String slotGroup, String slotLabel) {
        String name = withoutShowtime(title, slotGroup, slotLabel);
        return within(slotGroup + " " + slotLabel, name) ? "" : name;
    }


    /** 되풀이한 회차 글을 뺀 나머지다. 회차 글뿐이면 비어 있다. */
    static String withoutShowtime(String title, String slotGroup, String slotLabel) {
        List<String> words = split(title);
        // 이름과 회차 글 사이의 가운뎃점은 견주지 않는다
        List<Integer> places = IntStream.range(0, words.size()).filter(i -> !bare(words.get(i)).isEmpty()).boxed().toList();
        List<String> rest = places.stream().map(i -> bare(words.get(i))).toList();
        List<String> group = bareWords(slotGroup);
        List<String> label = bareWords(slotLabel);
        int from = 0;
        int to = rest.size();
        boolean groupLeft = true;
        boolean labelLeft = true;
        for (boolean atEnd : List.of(true, false)) {
            // 두 글의 차례는 어느 쪽이 먼저여도 된다. 하나를 뺀 뒤에 다른 하나가 드러난다
            for (boolean ofLabel : List.of(true, false, true)) {
                if (!(ofLabel ? labelLeft : groupLeft)) {
                    continue;
                }
                List<String> left = rest.subList(from, to);
                int repeated = ofLabel ? repeatedLabel(left, label, atEnd) : repeatedGroup(left, group, atEnd);
                if (repeated == 0) {
                    continue;
                }
                if (ofLabel) {
                    labelLeft = false;
                } else {
                    groupLeft = false;
                }
                if (atEnd) {
                    to -= repeated;
                } else {
                    from += repeated;
                }
            }
        }
        if (from >= to) {
            return "";
        }
        if (groupLeft && labelLeft) {
            return String.join(" ", words);
        }
        return String.join(" ", words.subList(places.get(from), places.get(to - 1) + 1));
    }


    /** 회차 글에 이 이름이 이미 들어 있는가. 한 낱말은 극장, 날짜, 상영관과 우연히 같을 수 있어 들어 있다고 보지 않는다. */
    private static boolean within(String showtime, String name) {
        List<String> words = bareWords(name);
        return words.size() != 1 && Collections.indexOfSubList(bareWords(showtime), words) >= 0;
    }


    /** 극장과 날짜는 두 낱말 이상을 차례대로 모두 적었을 때만 되풀이로 본다. */
    private static int repeatedGroup(List<String> rest, List<String> group, boolean atEnd) {
        return group.size() > 1 && group.size() <= rest.size() && edge(rest, group.size(), atEnd).equals(group) ? group.size() : 0;
    }


    /** 되풀이한 시각과 상영관의 낱말 수다. 시각이 든 가장 긴 글을 찾는다. 이름과 맞닿은 숫자는 "영화 2" 의 2 일 수 있고, 맨 앞의 시각 하나는 영화 이름일 수 있어 빼지 않는다. */
    private static int repeatedLabel(List<String> rest, List<String> label, boolean atEnd) {
        for (int size = Math.min(rest.size(), label.size()); size >= (atEnd ? 1 : 2); size--) {
            List<String> part = edge(rest, size, atEnd);
            String beside = atEnd ? part.getFirst() : part.getLast();
            if (!NUMBER.matcher(beside).matches() && part.stream().anyMatch(ShowtimeName::timed)
                && (Collections.indexOfSubList(label, part) >= 0 || reordered(part, label))) {
                return size;
            }
        }
        return 0;
    }


    /** 시각과 상영관의 차례만 바꿨는가. 글자뿐인 상영관은 영화 이름의 낱말일 수 있어 차례대로 적었을 때만 되풀이로 본다. */
    private static boolean reordered(List<String> part, List<String> label) {
        return part.stream().allMatch(word -> MIXED.matcher(word).matches()) && sorted(part).equals(sorted(label));
    }


    private static List<String> edge(List<String> words, int size, boolean atEnd) {
        return atEnd ? words.subList(words.size() - size, words.size()) : words.subList(0, size);
    }


    private static List<String> sorted(List<String> words) {
        var copy = new ArrayList<>(words);
        Collections.sort(copy);
        return copy;
    }


    private static List<String> split(String value) {
        return WORD.matcher(value).results().map(MatchResult::group).toList();
    }


    /** 상영 시간인 "120 분"은 그대로 두고 시각에 딸린 분만 붙여 견준다. */
    private static String clock(MatchResult match) {
        String hour = match.group(1);
        String minute = match.group(2) == null ? match.group(3) : match.group(2);
        if (minute == null) {
            return hour + "시";
        }
        return hour + ":" + (minute.length() == 1 ? "0" : "") + minute;
    }


    static List<String> bareWords(String value) {
        return split(value).stream().map(ShowtimeName::bare).filter(word -> !word.isEmpty()).toList();
    }


    /** 낱말의 앞뒤에 붙은 괄호와 쉼표를 뺀다. */
    private static String bare(String word) {
        return CLOCK.matcher(word).replaceAll(ShowtimeName::clock).replaceAll("^[(\\[,·]+|[)\\],·]+$", "");
    }
}
