package com.bifos.assistant.mcp.browser.application.dto;

import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.browser.application.dto.ScreenRead;
import java.util.Optional;
import java.util.function.BiFunction;

/**
 * 승인한 구매의 단추를 누르기 전과 뒤의 화면을 보는 판단이다.
 *
 * @param opened 누르기 전과 뒤의 화면을 받아, 결제되지 않고 주문서나 옵션 창만 열렸으면 결제하려고 더 누를 요소의 번호를 준다. 모르면 비어 있다
 * @param opensOnly 승인한 배송비도 주문 합계도 몰라 금액을 비교할 수 없을 때, 누를 단추가 주문서나 옵션 창만 여는지 본다. 그렇다고 답했으면 판단 뒤에 다시 읽은 화면이고, 그
 * 사이 화면이 바뀌었으면 읽는 동안 만난 창만 담은 읽지 못한 화면이다. 바로 결제될 수 있거나 모르면 비어 있다
 */
public record SubmitJudge(BiFunction<ScreenRead, ScreenRead, Optional<String>> opened, BiFunction<ScreenRead, PageStep, Optional<ScreenRead>> opensOnly) {
}
