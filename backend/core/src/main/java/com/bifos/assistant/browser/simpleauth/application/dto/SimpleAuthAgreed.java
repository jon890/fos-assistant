package com.bifos.assistant.browser.simpleauth.application.dto;

import java.util.List;
import java.util.UUID;

/**
 * 인증을 요청하며 필수 동의를 켰다. 듣는 쪽이 무엇에 동의했는지 대화에 남긴다.
 *
 * @param handoffId 넘기기 공개 번호
 * @param terms 켠 동의의 이름표. 사이트가 쓴 글이다
 */
public record SimpleAuthAgreed(UUID handoffId, List<String> terms) {

    public SimpleAuthAgreed {
        terms = List.copyOf(terms);
    }
}
