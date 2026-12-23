package com.bifos.assistant.connector.offer.domain.type;

/** 판매처 소식 받기 동의 한 줄의 상태다. */
public enum ConsentState {
    /** 동의 단추를 누르기 직전에 적었다. 결과를 받지 못하면 동의했는지 모르는 채로 남는다 */
    TRYING,
    /** 동의하고 쿠폰을 받았다 */
    RECEIVED,
    /** 동의했지만 쿠폰은 받지 못했다. 나중에 받은 것이 확인되면 {@link #RECEIVED} 가 된다 */
    NOT_RECEIVED,
    /** 이미 소식을 받던 판매처라 누르지 않았다. 새로 동의한 것이 아니라 화면에 보내지 않는다 */
    ALREADY;


    /** 다음 조회에서 결과를 확인해 바꿀 수 있는 상태인가. */
    public boolean unsettled() {
        return this == TRYING || this == NOT_RECEIVED;
    }
}
