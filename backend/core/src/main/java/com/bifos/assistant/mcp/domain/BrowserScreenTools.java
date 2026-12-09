package com.bifos.assistant.mcp.domain;

import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 화면을 다루는 「내 브라우저」 도구의 이름이다. 이 도구를 처음 쓰기 전에 브라우저 공통 요령을 읽는다({@code docs/features/browser/browser-playbook/spec.md}
 * 의 DECISION13). 탭 목록 보기와 탭 닫기는 화면을 읽거나 다루지 않아 들지 않는다. 읽은 비율 판정과 고침 제안의 방문 기록이 같은 목록을 쓴다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BrowserScreenTools {
    public static final String OPEN = "browser_page_open";
    public static final String READ = "browser_page_read";
    public static final String SCREENSHOT = "browser_page_screenshot";
    public static final String CLICK = "browser_page_click";
    public static final String ACT = "browser_page_act";
    public static final List<String> NAMES = List.of(OPEN, READ, SCREENSHOT, CLICK, ACT);
}
