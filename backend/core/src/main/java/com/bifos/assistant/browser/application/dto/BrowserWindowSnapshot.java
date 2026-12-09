package com.bifos.assistant.browser.application.dto;

import com.bifos.assistant.browser.domain.CdpTarget;
import java.util.List;

/** 한 번 조회한 현재 창과 화면에 표시할 창 목록이다. */
public record BrowserWindowSnapshot(CdpTarget current, List<CdpTarget> pages) {
}
