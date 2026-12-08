package com.bifos.assistant.browser.login.domain;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.function.IntPredicate;
import java.util.stream.Collectors;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 계정 고르기 화면의 계정 항목과 그 안의 글 덩어리다(docs/features/browser/in-chat-login/design.md 의 「PR9 동의와 계정 고르기」, 스펙 DECISION81).
 *
 * <p>항목 글은 보통 이름과 이메일이 함께라, 항목 전체가 아니라 그 안의 덩어리로 맞춘다. 덩어리는 화면 요약에서 그 항목을 품은 요소로 묶인 글(
 * {@link LoginScreenDigest.Text#within()})이고, 없으면 요소의 이름표다. 앞뒤 공백을 지우고 이어진 공백을 하나로 둔 뒤 빈 덩어리는 빼고, 항목마다 앞
 * {@value #MAX_CHUNKS}개만 쓴다. 맞는 항목이 둘 이상이거나 없으면 고르지 않는다. 덩어리 글은 계정 정보라 {@link #toString()} 과 로그에 내지 않는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class AccountItems {

    /** 항목마다 쓰는 덩어리 수다. 기억하는 HMAC 수도 같다. */
    public static final int MAX_CHUNKS = 3;

    private final Map<Integer, LoginScreenDigest.Element> elements = new LinkedHashMap<>();
    private final Map<Integer, List<String>> chunks = new LinkedHashMap<>();


    /**
     * 판단이 고른 계정 항목 번호로 항목을 모은다. 요약에 없는 번호, 같은 번호, {@code exclude}(동의 허용 단추)는 뺀다.
     *
     * @param exclude 항목으로 보지 않을 요소 번호. 없으면 null 이다
     */
    public static AccountItems of(LoginScreenDigest digest, List<Integer> accounts, Integer exclude) {
        AccountItems items = new AccountItems();
        for (Integer n : accounts) {
            if (n == null || n.equals(exclude) || items.elements.containsKey(n)) {
                continue;
            }
            digest.element(n).ifPresent(element -> {
                List<String> found = digest.texts().stream().filter(text -> text.within() == n).map(text -> normalize(text.text()))
                    .filter(text -> !text.isEmpty()).limit(MAX_CHUNKS).collect(Collectors.toCollection(ArrayList::new));
                if (found.isEmpty() && !normalize(element.label()).isEmpty()) {
                    found.add(normalize(element.label()));
                }
                if (!found.isEmpty()) {
                    items.elements.put(n, element);
                    items.chunks.put(n, List.copyOf(found));
                }
            });
        }
        return items;
    }


    /** 덩어리가 있는 항목 요소다. 화면 차례다. */
    public List<LoginScreenDigest.Element> items() {
        return List.copyOf(elements.values());
    }


    /** 그 항목의 덩어리다. 없는 항목이면 빈 목록이다. */
    public List<String> chunks(int n) {
        return chunks.getOrDefault(n, List.of());
    }


    /**
     * 덩어리 하나가 저장 아이디와 글자가 같은 항목이 하나뿐이면 그 항목이다. 대소문자를 접지 않는다. 받은 바이트는 비교한 뒤 지운다.
     *
     * @param username 저장 아이디의 UTF-8 바이트
     */
    public Optional<LoginScreenDigest.Element> byUsername(byte[] username) {
        try {
            if (username.length == 0) {
                return Optional.empty();
            }
            return only(n -> chunks.get(n).stream().anyMatch(chunk -> {
                byte[] bytes = chunk.getBytes(StandardCharsets.UTF_8);
                return Arrays.equals(bytes, username);
            }));
        } finally {
            Arrays.fill(username, (byte)0);
        }
    }


    /**
     * 덩어리의 HMAC 이 기억한 값을 모두 품은 항목이 하나뿐이면 그 항목이다. 기억한 값이 비면 늘 빈 값이다. 비면 모든 항목이 조건을 맞춰 아무 계정이나 고르게
     * 되기 때문이다.
     *
     * @param remembered 사이트 줄에 기억한 계정의 HMAC
     * @param mac 덩어리의 HMAC 을 내는 함수. 내지 못하면 빈 값이고 그 덩어리는 맞지 않는다
     */
    public Optional<LoginScreenDigest.Element> byRemembered(List<String> remembered, Function<String, Optional<String>> mac) {
        if (remembered.isEmpty()) {
            return Optional.empty();
        }
        Set<String> wanted = Set.copyOf(remembered);
        return only(n -> chunks.get(n).stream().map(mac).flatMap(Optional::stream).collect(Collectors.toSet()).containsAll(wanted));
    }


    private Optional<LoginScreenDigest.Element> only(IntPredicate matches) {
        List<Integer> found = chunks.keySet().stream().filter(matches::test).toList();
        return found.size() == 1 ? Optional.of(elements.get(found.getFirst())) : Optional.empty();
    }


    /** 앞뒤 공백을 지우고 이어진 공백을 하나로 둔다. */
    static String normalize(String text) {
        return text == null ? "" : text.strip().replaceAll("(?U)\\s+", " ");
    }


    @Override
    public String toString() {
        return "AccountItems[" + elements.size() + "개, 글 숨김]";
    }
}
