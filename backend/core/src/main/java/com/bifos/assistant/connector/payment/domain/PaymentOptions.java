package com.bifos.assistant.connector.payment.domain;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 승인한 옵션과 내역에 보인 옵션의 비교다. 둘 다 화면에서 읽은 글이라 표기가 다를 수 있어, 분명히 같을 때와 분명히 다를 때를 따로 묻고 그 사이는 모른다고 본다.
 *
 * <p>글자와 숫자의 토막으로 나눠 비교한다. 이름표("색상: 검정"), 띄어쓰기, 좌석 번호의 단위와 앞의 0 은 차이로 보지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class PaymentOptions {
    /** 이보다 짧은 글은 다른 글에 들어 있어도 같은 옵션으로 보지 않는다. {@code L} 과 {@code XL} 은 다르다. */
    private static final int PARTIAL_MIN = 2;
    /** 좌석 번호에 붙는 단위다. 지우면 앞뒤 숫자가 붙어 다른 자리가 되므로 빈칸으로 바꾼다. */
    private static final Pattern SEAT_UNIT = Pattern.compile("(?<=[a-z0-9])(구역|블록|좌석|[열행번호석층])|(?<=[가-힣])[열행](?=\\s*[0-9])");
    private static final Pattern PIECE = Pattern.compile("[0-9]+|[a-z]+|[\\p{L}&&[^a-z]]+");


    /** 분명히 같은 옵션인가. 차례와 나눠 적은 방법은 차이로 보지 않는다. */
    static boolean same(List<String> one, List<String> other) {
        return Set.copyOf(values(one)).equals(Set.copyOf(values(other)));
    }


    /** 같은 옵션일 수 있는가. 한쪽이 보이지 않거나, 한쪽의 토막이 모두 다른 쪽에 있으면 그렇다. */
    static boolean maybeSame(List<String> one, List<String> other) {
        var left = values(one).stream().flatMap(List::stream).toList();
        var right = values(other).stream().flatMap(List::stream).toList();
        return within(left, right) || within(right, left);
    }


    static boolean shown(List<String> options) {
        return !values(options).isEmpty();
    }


    /** 숫자는 같은 수만큼 있어야 한다. {@code 1열 1번} 은 {@code 1열 2번} 에 들어 있지 않다. */
    private static boolean within(List<String> some, List<String> all) {
        var numbers = new ArrayList<>(all);
        return some.stream().allMatch(piece -> number(piece) ? numbers.remove(piece) : all.stream().anyMatch(candidate -> alike(piece, candidate)));
    }


    private static boolean alike(String one, String other) {
        return one.equals(other) || !number(other) && Math.min(one.length(), other.length()) >= PARTIAL_MIN && (one.contains(other) || other.contains(one));
    }


    private static boolean number(String piece) {
        return Character.isDigit(piece.charAt(0));
    }


    private static List<List<String>> values(List<String> options) {
        return options == null ? List.of() : options.stream().flatMap(option -> Arrays.stream(option.split("[/,|·+]")))
            .map(PaymentOptions::unlabeled).map(PaymentOptions::pieces).filter(pieces -> !pieces.isEmpty()).toList();
    }


    private static List<String> pieces(String value) {
        var out = new ArrayList<String>();
        var matcher = PIECE.matcher(SEAT_UNIT.matcher(value.toLowerCase(Locale.ROOT)).replaceAll(" "));
        while (matcher.find()) {
            String piece = matcher.group();
            if (number(piece)) {
                out.add(piece.replaceFirst("^0+(?=[0-9])", ""));
            } else if (!out.isEmpty() && !number(out.getLast()) && latin(out.getLast()) == latin(piece)) {
                // 띄어 쓴 한 낱말일 수 있다
                out.set(out.size() - 1, out.getLast() + piece);
            } else {
                out.add(piece);
            }
        }
        return List.copyOf(out);
    }


    private static boolean latin(String piece) {
        return piece.charAt(0) >= 'a' && piece.charAt(0) <= 'z';
    }


    private static String unlabeled(String value) {
        String rest = value.substring(Math.max(value.lastIndexOf(':'), value.lastIndexOf('：')) + 1);
        return rest.isBlank() ? value : rest;
    }
}
