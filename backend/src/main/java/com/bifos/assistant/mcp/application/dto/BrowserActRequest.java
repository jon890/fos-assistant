package com.bifos.assistant.mcp.application.dto;

import com.bifos.assistant.browser.application.dto.PageStep;
import java.util.List;

/**
 * 화면 묶음 조작 카드에 넣을 것이다(docs/features/agent-browser/design.md 의 「PR3 화면 묶음 조작」). 요소 이름과 제목은 카드를 띄우기 직전에
 * 읽은 화면의 것이다.
 *
 * @param screen 그 화면에서 남은 단계의 승인 지문({@code PageRead.screen(List)}). 카드에 보이지 않는다
 * @param title 탭 제목. 페이지가 정한 글이다
 * @param site 탭 주소의 호스트
 * @param stopLabel 모든 단계 뒤에 사람에게 넘길 사람만 할 단추의 이름. 없으면 {@code null}
 */
public record BrowserActRequest(String tabId, String screen, String title, String site, List<Step> steps, String stopLabel) {

    public BrowserActRequest {
        steps = List.copyOf(steps);
    }


    /**
     * 단계 하나와 그 요소의 이름이다.
     *
     * @param checked 켜고 끄는 대상이면 지금 켜졌는지. 모르거나 켜고 끄는 대상이 아니면 {@code null}. 카드 줄에 「켜기」, 「끄기」 로 보인다
     * @param radio 라디오 단추인가. 눌러도 꺼지지 않으므로 카드 줄은 「고르기」 다
     */
    public record Step(PageStep step, String label, Boolean checked, boolean radio) {

        public Step(PageStep step, String label) {
            this(step, label, null, false);
        }
    }
}
