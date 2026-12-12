package com.bifos.assistant.mcp.domain;

import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 화면 도구의 공개와 쓰기 판정을 정한다. 브라우저 공통 요령을 읽은 비율도 이 도구를 기준으로 센다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BrowserScreenTools {
    public static final String OPEN = "browser_page_open";
    public static final String READ = "browser_page_read";
    public static final String SCREENSHOT = "browser_page_screenshot";
    public static final String CLICK = "browser_page_click";
    public static final String ACT = "browser_page_act";

    public static final Map<String, Rule> RULES = Map.of(
        READ, new Rule(Kind.READ, false, false),
        SCREENSHOT, new Rule(Kind.READ, false, false),
        OPEN, new Rule(Kind.CHANGE, false, false),
        CLICK, new Rule(Kind.CHANGE, false, false),
        ACT, new Rule(Kind.CHANGE, true, false));
    public static final List<String> NAMES = RULES.keySet().stream().sorted().toList();


    public enum Kind {
        READ,
        CHANGE
    }

    public record Rule(Kind kind, boolean requiresWrite, boolean requiresApproval) {
    }
}
