package com.bifos.assistant.browser.login.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 이 로그인의 아이디와 비밀번호를 저장하는지 카드에 알리는 상태다(docs/features/connectors/card-statement/design.md 의 「지키는 규칙」).
 *
 * @param state {@link #SAVED}(저장하거나 저장했다), {@link #NOT_SAVED}(저장하지 않는다), {@link #UNKNOWN}(화면을 아직 판단하지 않아 모른다)
 * @param reason 저장하지 않은 까닭. {@link Reason#FINANCIAL} 이나 {@link Reason#UNJUDGED} 이고, 사용자가 저장을 껐거나 저장할 값이 없던 것처럼 알릴 까닭이 아니면 null 이며
 * 응답에서 뺀다
 * @param storedUnused 전에 저장한 값이 있는데 저장하지 않는 로그인이라 넣지 않았는가
 */
public record ValueSavingState(String state, @JsonInclude(JsonInclude.Include.NON_NULL) String reason, boolean storedUnused) {


    public static final String SAVED = "saved";
    public static final String NOT_SAVED = "not_saved";
    public static final String UNKNOWN = "unknown";

    /** 저장하지 않은 까닭의 값이다. */
    @NoArgsConstructor(access = AccessLevel.PRIVATE)
    public static final class Reason {
        /** 돈을 옮기거나 금융 거래 내역을 볼 수 있는 사이트다. */
        public static final String FINANCIAL = "financial";
        /** 저장해도 되는 사이트인지 판단을 받지 못했다. */
        public static final String UNJUDGED = "unjudged";
    }
}
