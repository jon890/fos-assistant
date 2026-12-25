package com.bifos.assistant.mcp.browser.application.dto;

import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import com.bifos.assistant.mcp.application.dto.MoneyPress;
import java.util.List;

/**
 * 조작 직전에 누르기의 결과를 확인할 물음이다.
 *
 * @param screen 방금 읽은 화면
 * @param readAt 그 화면을 읽은 직후의 {@link System#nanoTime()}. 흐르는 시각이 그동안 지난 만큼만 달라졌는지 본다
 * @param pressed 실제로 누르거나 고를 단계. 글자 넣기와 사람에게 넘길 마지막 단계는 없다
 * @param submits 승인한 구매의 결제 제출인가. 승인 조건은 제출 경로가 대조한다
 * @param money 비서가 낸 결과. 승인한 구매를 이어 가는 호출이면 없을 수 있다
 */
public record MoneyPressAsk(McpCaller caller, ScreenRead screen, long readAt, List<PageStep> pressed, boolean submits, MoneyPress money) {
}
