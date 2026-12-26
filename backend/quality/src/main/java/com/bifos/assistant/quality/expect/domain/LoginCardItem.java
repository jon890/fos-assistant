package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.connector.action.domain.type.ActionStatus;
import java.util.Arrays;
import java.util.List;

/** 그 대화의 마지막 로그인 카드의 상태를 본다. 미달의 대상은 {@code <기대>/<실제>} 다. */
public final class LoginCardItem extends ExpectItem<String> {

    /** 로그인 카드가 없어야 함을 뜻한다. */
    private static final String NO_CARD = "none";


    public LoginCardItem() {
        super(ExpectKeys.LOGIN_CARD);
    }


    @Override
    public String problem(String expected) {
        return NO_CARD.equals(expected) || Arrays.stream(ActionStatus.values()).anyMatch(status -> status.name().equals(expected)) ? null
            : "has an unknown loginCard " + expected;
    }


    @Override
    public List<String> misses(String expected, ExpectSource source) {
        String observed = source.loginCard() == null ? NO_CARD : source.loginCard();
        return expected.equals(observed) ? List.of() : List.of("LOGIN_CARD:" + expected + "/" + observed);
    }
}
