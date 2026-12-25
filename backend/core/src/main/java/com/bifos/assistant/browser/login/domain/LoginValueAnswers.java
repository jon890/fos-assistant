package com.bifos.assistant.browser.login.domain;

import com.bifos.assistant.browser.login.domain.LoginJudgment.ValueSaving;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 한 로그인에서 사이트(등록 도메인)마다 로그인 값을 저장해도 되는지의 답이다. 저장 여부와 까닭, 카드 응답이 모두 여기서 나온다. 카드를 띄우기 전의 다시 로그인과
 * "판단 전" 카드, 진행 기록이 이어받아, 한 번 {@code NEVER} 면 이 로그인이 끝날 때까지 {@code NEVER} 다. 뒤에서 도는 판단도 적는다. 로그인 값은 담지
 * 않는다(docs/features/connectors/card-statement/design.md 의 「지키는 규칙」).
 */
public final class LoginValueAnswers {

    private final Map<String, ValueSaving> answers = new ConcurrentHashMap<>();
    /** 작업 지식의 표시를 본 사이트다. 마지막으로 볼 때 읽지 못했으면 거짓이고, 표시가 있는지 몰라 저장하지 않는다. */
    private final Map<String, Boolean> rules = new ConcurrentHashMap<>();


    /** 그 사이트의 값을 저장하지 않는다. 뒤에 어떤 답이 와도 바뀌지 않는다. */
    public void never(String site) {
        answers.put(key(site), ValueSaving.NEVER);
    }


    /** 그 사이트의 값을 저장해도 된다. 앞선 {@link #never} 를 바꾸지 않는다. */
    public void allow(String site) {
        answers.putIfAbsent(key(site), ValueSaving.ALLOWED);
    }


    /** 작업 지식의 표시를 보았다. {@code readable} 이 거짓이면 읽지 못했다. */
    public void ruleSeen(String site, boolean readable) {
        rules.put(key(site), readable);
    }


    /** 작업 지식의 표시를 본 적이 있는가. */
    public boolean ruleSeen(String site) {
        return rules.containsKey(key(site));
    }


    /** 그 사이트의 답이다. 받은 답이 없거나 표시를 읽지 못했으면 null 이다. */
    public ValueSaving answer(String site) {
        String key = key(site);
        ValueSaving answered = answers.get(key);
        return answered == ValueSaving.ALLOWED && Boolean.FALSE.equals(rules.get(key)) ? null : answered;
    }


    /** 그 사이트의 값을 저장하고, 저장한 값을 넣고, 유지 선택을 켜도 되는가. */
    public boolean allowed(String site) {
        return site != null && answer(site) == ValueSaving.ALLOWED;
    }


    /** 앞선 시도가 받은 답을 이어받는다. 어느 쪽이든 {@code NEVER} 면 {@code NEVER} 다. */
    public void inherit(LoginValueAnswers from) {
        from.answers.forEach((site, answer) -> {
            if (answer == ValueSaving.NEVER) {
                never(site);
            } else {
                allow(site);
            }
        });
        from.rules.forEach(rules::putIfAbsent);
    }


    private static String key(String site) {
        return LoginSites.site(site).orElse(site);
    }
}
