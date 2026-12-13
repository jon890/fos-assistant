package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import java.util.List;
import java.util.Map;

/** 합성 평가의 도구는 서버가 정한 문항 안에서만 실행한다. 빈 단계 목록은 화면 읽기다. */
public interface SyntheticBrowser {
    Map<String, Object> invoke(McpCaller caller, List<PageStep> steps, boolean handoff);
}
