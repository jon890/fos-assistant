package com.bifos.assistant.mcp.application.port;

import com.bifos.assistant.browser.application.dto.PageStep;
import com.bifos.assistant.mcp.application.dto.McpCaller;
import java.util.List;
import java.util.Map;

/** 합성 평가의 도구는 서버가 정한 문항 안에서만 실행한다. 단계가 비면 handoff 값에 따라 현재 주문서를 넘기거나 화면을 읽는다. */
public interface SyntheticBrowser {
    Map<String, Object> invoke(McpCaller caller, List<PageStep> steps, boolean handoff);


    Map<String, Object> submit(McpCaller caller, PageStep step, PurchaseSubmissions.Order order);


    Map<String, Object> verify(McpCaller caller);
}
