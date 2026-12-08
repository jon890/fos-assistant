package com.bifos.assistant.connector.offer.domain.type;

/**
 * 상품 고르기 카드를 누가 골랐는지다. 고른 값 JSON({@code product_offer.choice})의 {@code by} 키에 이름 그대로 적는다
 * (docs/features/connectors/purchase-flow/design.md 의 「PR6 카드 한 장(서버)」). 키가 없는 옛 카드는 사람이 고른 것으로 본다.
 */
public enum OfferPicker {
    /** 사람이 판매처 단추를 눌렀다 */
    USER,
    /** 사용자가 고르기를 맡겨 쇼핑 담당이 골랐다 */
    DELEGATED,
    /** 후보가 하나라 쇼핑 담당이 골랐다 */
    SINGLE;


    /** 고른 값 JSON 의 {@code by} 글을 읽는다. 없거나 모르는 값은 사람이다. */
    public static OfferPicker of(String written) {
        if (written == null) {
            return USER;
        }
        try {
            return valueOf(written);
        } catch (IllegalArgumentException ex) {
            return USER;
        }
    }


    /** 쇼핑 담당이 골랐다. 사람의 판매처 승인이 아니다. */
    public boolean agent() {
        return this != USER;
    }
}
