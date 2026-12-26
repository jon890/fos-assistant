package com.bifos.assistant.mcp.application.dto;

import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.mcp.tool.payment.application.port.PaymentHandoffs;
import java.util.List;

/**
 * 화면 묶음 조작 카드에 넣을 것이다(docs/features/browser/agent-browser/design.md 의 「PR3 화면 묶음 조작」). 요소 이름과 제목은 카드를 띄우기 직전에
 * 읽은 화면의 것이다.
 *
 * @param screen 그 화면에서 남은 단계의 승인 지문({@code PageRead.screen(List)}). 카드에 보이지 않는다
 * @param title 탭 제목. 페이지가 정한 글이다
 * @param site 탭 주소의 호스트
 * @param stopLabel 모든 단계 뒤에 사람에게 넘길 사람만 할 단추의 이름. 없으면 {@code null}
 * @param sheet 결제로 넘길 때 비서가 화면에서 읽은 주문서 요약. 없으면 {@code null}
 * @param stopPayment 멈출 단추의 사람 몫 까닭이 결제({@code payment})인가. 참이면 넘긴 카드를 결제 묶음으로 만든다
 */
public record BrowserActRequest(String tabId, String screen, String title, String site, List<Step> steps, String stopLabel, boolean stopPayment,
    PaymentHandoffs.Order sheet) {

    public BrowserActRequest {
        steps = List.copyOf(steps);
    }


    public BrowserActRequest(String tabId, String screen, String title, String site, List<Step> steps, String stopLabel) {
        this(tabId, screen, title, site, steps, stopLabel, false, null);
    }


    /**
     * 단계 하나와 그 요소의 이름이다.
     *
     * @param checked 대상이 켜고 끄는 요소일 때 그 켜짐 상태. 켜고 끄는 요소가 아니거나 모르면 {@code null} 이다
     */
    public record Step(PageStep step, String label, Boolean checked) {

        public Step(PageStep step, String label) {
            this(step, label, null);
        }
    }
}
