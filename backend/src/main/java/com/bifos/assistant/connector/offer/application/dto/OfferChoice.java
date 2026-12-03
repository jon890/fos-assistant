package com.bifos.assistant.connector.offer.application.dto;

import java.util.Map;

/**
 * 판매처 단추가 보낸 고른 값이다. 금액은 담지 않는다. 서버가 카드 원문으로 다시 계산한다.
 *
 * @param seller 카드 원문 {@code sellers} 의 번호(0부터)
 * @param options 옵션 묶음 이름마다 고른 값 글
 * @param quantity 수량. 1에서 99
 */
public record OfferChoice(int seller, Map<String, String> options, int quantity) {
    public OfferChoice {
        options = options == null ? Map.of() : Map.copyOf(options);
    }
}
