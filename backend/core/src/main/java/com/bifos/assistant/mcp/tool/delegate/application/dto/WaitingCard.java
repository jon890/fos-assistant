package com.bifos.assistant.mcp.tool.delegate.application.dto;

import com.fasterxml.jackson.annotation.JsonProperty;
import java.time.Instant;

/**
 * 이 대화에서 사용자를 기다리는 카드 하나다. 카드의 입력값과 금액은 담지 않는다.
 *
 * @param name 카드의 사이트와 단계나 승인할 일의 이름. 바깥 글이 섞일 수 있어 감싼 채다
 * @param since 카드가 뜬 시각
 * @param holdsBrowser 이 카드가 열려 있어 사용자의 브라우저를 다른 일이 쓰지 못하는가
 */
public record WaitingCard(Kind kind, String name, Instant since, @JsonProperty("holds_browser") boolean holdsBrowser) {

    /** 사용자가 무엇을 하는 카드인가다. */
    public enum Kind {
        /** 넘겨받은 화면이나 로그인, 연결 카드를 마친다 */
        @JsonProperty("handoff")
        HANDOFF,
        /** 승인하거나 거절한다 */
        @JsonProperty("approval")
        APPROVAL,
        /** 승인한 실행의 결과를 알 수 없어 그 서비스에서 확인한다. 다시 실행하지 않는다 */
        @JsonProperty("result_check")
        RESULT_CHECK,
        /** 상품을 고르거나 읽은 주문서의 결제를 정한다 */
        @JsonProperty("purchase_choice")
        PURCHASE_CHOICE
    }
}
