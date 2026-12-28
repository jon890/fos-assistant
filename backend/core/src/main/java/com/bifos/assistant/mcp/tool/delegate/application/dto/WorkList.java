package com.bifos.assistant.mcp.tool.delegate.application.dto;

import com.bifos.assistant.mcp.browser.application.dto.BrowserHolder;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * 이 대화에서 아직 끝나지 않은 일의 목록이다.
 *
 * @param waitingCards 이 대화에서 사용자를 기다리는 카드. 맡긴 일이 없어도 카드가 있으면 남은 일이 있다
 * @param browserHolder 브라우저 차례를 기다리는 하위 작업이 있을 때, 지금 브라우저를 쓰는 일
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record WorkList(
    List<WorkState> works, @JsonProperty("waiting_cards") List<WaitingCard> waitingCards, @JsonProperty("browser_holder") @Nullable BrowserHolder browserHolder) {
}
