package com.bifos.assistant.browser.login.application.dto;

import com.bifos.assistant.browser.login.domain.type.WayKind;
import com.bifos.assistant.shared.util.Sha256;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;

/**
 * 로그인 방법 고르기다(docs/features/browser/in-chat-login/flow.md 의 「로그인 방법 고르기」). 화면 글은 카드 응답에만 나간다.
 *
 * @param options 고를 방법. 쉬운 차례이고, 방법을 고르는 단계({@code METHOD})가 아니면 비어 있다
 * @param why 첫 방법을 권하는 까닭 한 줄. 없으면 null 이다
 * @param back "다른 방법" 의 번호. 돌아갈 목록이 없으면 null 이다
 */
public record LoginWays(List<Option> options, @JsonInclude(JsonInclude.Include.NON_NULL) String why,
    @JsonInclude(JsonInclude.Include.NON_NULL) String back) {

    public LoginWays {
        options = List.copyOf(options);
    }


    /** 종류마다 하나인 방법의 번호다. 화면이 바뀌어도 같아, 카드를 다시 그리는 사이에 눌러도 그 방법을 찾는다. 간편 로그인은 단추마다 번호가 다르다. */
    public static String choiceId(WayKind kind) {
        return Sha256.hex16("way\n" + kind.wire());
    }


    /** 방법 하나다. {@code name} 은 화면의 글이고 없으면 null 이라 웹이 종류의 기본 이름을 보인다. {@code site} 는 간편 로그인 제공자의 등록 도메인이다. */
    public record Option(String id, WayKind kind, @JsonInclude(JsonInclude.Include.NON_NULL) String name,
        @JsonInclude(JsonInclude.Include.NON_NULL) String site) {
    }
}
