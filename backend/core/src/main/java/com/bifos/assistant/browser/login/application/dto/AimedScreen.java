package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import java.util.Collection;
import java.util.Map;

/**
 * 비서의 조작 도구가 노리는 요소를 꼭 담아 읽은 화면이다.
 *
 * @param digest 화면 요약
 * @param refs 읽기 식의 요소 번호가 가리킨 요약 번호. 요약과 한 번에 읽어 그사이 바뀐 화면의 번호가 섞이지 않는다
 */
public record AimedScreen(LoginScreenDigest digest, Map<String, Integer> refs) {

    public AimedScreen {
        refs = Map.copyOf(refs);
    }


    /** 노리는 요소가 없거나 요약에서 찾지 못한 화면이다. */
    public AimedScreen(LoginScreenDigest digest) {
        this(digest, Map.of());
    }


    /** 노린 요소가 모두 {@code signatures} 안의 요소인가. 하나라도 이 화면에서 찾지 못하면 거짓이다. */
    public boolean aimsOnly(Collection<String> wanted, Collection<String> signatures) {
        Map<Integer, String> now = digest.signatures();
        return !wanted.isEmpty() && wanted.stream().map(refs::get).allMatch(n -> n != null && signatures.contains(now.getOrDefault(n, "")));
    }
}
