package com.bifos.assistant.connector.payment.domain;

import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 승인한 옵션과 내역에 보인 옵션의 비교다. 둘 다 화면에서 읽은 글이라 표기가 다를 수 있어, 분명히 다를 때만 다르다고 한다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
final class PaymentOptions {
    /** 이보다 짧은 글은 다른 글에 들어 있어도 같은 옵션으로 보지 않는다. {@code L} 과 {@code XL} 은 다르다. */
    private static final int PARTIAL_MIN = 2;
    /** 좌석 번호에 붙는 단위다. {@code C열 4번} 과 {@code C4} 는 같은 자리다. */
    private static final Pattern SEAT_UNIT = Pattern.compile("(?<=[a-z0-9])(구역|블록|좌석|[열행번호석층])|[열행](?=[0-9])");


    /** 같은 옵션일 수 있는가. 한쪽이 보이지 않거나, 한쪽의 옵션이 모두 다른 쪽에 있으면 그렇다. 이름표("색상: 검정")와 띄어쓰기, 좌석 번호의 단위, 차례, 나눠 적은 방법은 차이로 보지 않는다. */
    static boolean maybeSame(List<String> one, List<String> other) {
        var left = values(one);
        var right = values(other);
        return left.isEmpty() || right.isEmpty() || within(left, right) || within(right, left);
    }


    private static boolean within(Set<String> some, Set<String> all) {
        return some.stream().allMatch(value -> all.stream().anyMatch(candidate -> alike(value, candidate)));
    }


    private static boolean alike(String one, String other) {
        return one.equals(other) || Math.min(one.length(), other.length()) >= PARTIAL_MIN && (one.contains(other) || other.contains(one));
    }


    private static Set<String> values(List<String> options) {
        return options == null ? Set.of() : options.stream().flatMap(option -> Arrays.stream(option.split("[/,|·+]")))
            .map(PaymentOptions::unlabeled).map(PaymentOrderMatch::normalize)
            .map(value -> SEAT_UNIT.matcher(value).replaceAll("")).filter(value -> !value.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }


    private static String unlabeled(String value) {
        String rest = value.substring(Math.max(value.lastIndexOf(':'), value.lastIndexOf('：')) + 1);
        return rest.isBlank() ? value : rest;
    }
}
