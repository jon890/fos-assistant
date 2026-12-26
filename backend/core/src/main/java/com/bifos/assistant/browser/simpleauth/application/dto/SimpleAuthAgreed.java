package com.bifos.assistant.browser.simpleauth.application.dto;

import java.util.List;
import java.util.UUID;

/**
 * 인증을 요청하며 필수 동의를 켰거나, 사이트가 스스로 고른 라디오를 켜진 채 보냈다. 듣는 쪽이 대화에 남긴다.
 *
 * @param handoffId 넘기기 공개 번호
 * @param terms 켠 동의의 이름표. 사이트가 쓴 글이다
 * @param radios 켜진 채 보낸 라디오의 묻는 글과 고른 값. 본인 정보를 가린 사이트의 글이다
 */
public record SimpleAuthAgreed(UUID handoffId, List<String> terms, List<String> radios) {

    public SimpleAuthAgreed {
        terms = List.copyOf(terms);
        radios = List.copyOf(radios);
    }
}
