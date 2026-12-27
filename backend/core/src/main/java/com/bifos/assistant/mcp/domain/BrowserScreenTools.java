package com.bifos.assistant.mcp.domain;

import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.List;
import java.util.Map;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 화면 도구의 공개와 쓰기 판정을 정한다. 브라우저 공통 요령을 읽은 비율도 이 도구를 기준으로 센다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class BrowserScreenTools {
    public static final String OPEN = McpToolName.BROWSER_PAGE_OPEN.wire();
    public static final String READ = McpToolName.BROWSER_PAGE_READ.wire();
    public static final String SCREENSHOT = McpToolName.BROWSER_PAGE_SCREENSHOT.wire();
    public static final String CLICK = McpToolName.BROWSER_PAGE_CLICK.wire();
    public static final String ACT = McpToolName.BROWSER_PAGE_ACT.wire();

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
