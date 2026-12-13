package com.bifos.assistant.connector.payment.application.dto;

import com.bifos.assistant.browser.application.dto.PageRead;
import java.util.List;

/**
 * 판단이 고른 확정 단추와 화면에 보인 값이다.
 *
 * @param ref 확정 단추의 요소 번호
 * @param screen 판단 때 그 요소의 화면 지문({@link PageRead#screen(List)}). 누르기 직전에 같은지 다시 본다
 * @param optionsMatch 보인 옵션이 승인값과 같은가. 보이지 않으면 null
 * @param quantity 보인 수량. 보이지 않으면 null
 * @param finalKrw 보인 최종 결제 금액. 보이지 않으면 null
 */
public record PaymentConfirmTarget(String ref, String screen, boolean productMatches, Boolean optionsMatch, Integer quantity, Long finalKrw) {


    /** 요소 번호와 화면 지문을 나누는 표시다. 요소 번호에는 나오지 않는다. */
    public static final String TOKEN_MARK = "@";

    /** 확정 누르기 경계({@code PaymentSubmission.confirm})에 넘기는 값이다. */
    public String token() {
        return ref + TOKEN_MARK + screen;
    }
}
