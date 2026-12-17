package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.LoginForm;
import com.bifos.assistant.browser.login.domain.LoginScreenDigest;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import tools.jackson.databind.JsonNode;

/**
 * 브라우저 서비스로 한 번 읽은 화면이다. {@code form} 은 최상위 판정, {@code digest} 는 판단과 경계가 보는 화면 요약, {@code documents} 는 서비스가 읽은
 * 문서 목록 그대로이고, {@code picks} 는 요약의 요소 번호마다 서비스가 다시 찾을 값이다. {@code basics} 는 최상위 판정의 칸 종류마다 그 칸의 요약
 * 번호다. 판단 없이 여는 기본 카드가 넣을 칸을 고를 때 쓴다. {@code refs} 는 읽기 식의 요소 번호가 가리킨 요약 번호, {@code authFields} 는 간편인증
 * 범위의 요약 번호, {@code options} 는 고를 칸의 선택지 글이다. 넣기와 누르기 요청은 이 읽기의 문서 목록과 요소 값을 붙인다.
 */
public record LoginServiceScreen(LoginForm form, LoginScreenDigest digest, JsonNode documents, Map<Integer, LoginElementPick> picks,
    Map<String, Integer> basics, Map<String, Integer> refs, Set<Integer> authFields, Map<Integer, List<String>> options) {

    public LoginServiceScreen {
        picks = Map.copyOf(picks);
        basics = Map.copyOf(basics);
        refs = Map.copyOf(refs);
        authFields = Set.copyOf(authFields);
        options = Map.copyOf(options);
    }


    /** 서비스가 읽은 그 서명의 요소가 하나뿐이면 그 요약 번호다. 없거나 둘 이상이면 빈 값이다. */
    public Optional<Integer> bySignature(String signature) {
        List<Integer> found = picks.entrySet().stream().filter(entry -> entry.getValue().signature().equals(signature)).map(Map.Entry::getKey).toList();
        return found.size() == 1 ? Optional.of(found.getFirst()) : Optional.empty();
    }


    /** 요약의 그 번호 요소를 서비스가 다시 찾을 값이다. 없으면 빈 값이다. */
    public Optional<LoginElementPick> pick(int n) {
        return Optional.ofNullable(picks.get(n));
    }
}
