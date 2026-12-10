package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.browser.domain.CdpTarget;
import java.util.List;

/**
 * 한 번 조회한 현재 창과 화면에 표시할 창 목록이다.
 *
 * @param attached 지금 화면이 바탕 화면이 아니라 그 뒤에 뜬 딸린 창인가
 */
public record BrowserWindowSnapshot(CdpTarget current, List<CdpTarget> pages, boolean attached) {
}
