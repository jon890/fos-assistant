package com.bifos.assistant.mcp.browser.application.dto;

import com.bifos.assistant.proactive.check.application.dto.BriefingContext.Web;
import com.bifos.assistant.proactive.check.application.port.BriefingWebOutcomes.Outcome;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 루트 실행 하나의 범위와 연 화면, 서비스마다의 마감과 결과다. 범위 판정({@code BriefingBrowserScope})만 칸을 바꾸고, 바꾸거나 읽을 때 이 객체를 잠근다.
 * 도구는 판정이 돌려준 이 값을 그대로 다시 넘기기만 한다.
 */
public final class BrowserScopeRoot {

    private final boolean briefing;
    private final boolean limited;
    private final List<Web> services;
    private final Instant createdAt;
    private final Instant runEnd;
    private final Map<String, Instant> deadlines = new HashMap<>();
    private final Map<String, Outcome> outcomes = new HashMap<>();
    private Web current;
    private Instant openedAt;


    /**
     * @param briefing 브리핑 루트인가. 아니면 [이어 하기] 읽기 turn 의 루트다
     * @param limited 범위를 받는 실행인가. 브리핑 루트와 [이어 하기] 읽기 turn 이다. 거짓이면 판정하지 않는 보통 실행이다
     * @param services 범위의 웹 서비스. 범위를 받는데 비어 있으면 브라우저 도구를 모두 거절한다
     * @param createdAt 이 범위를 처음 본 때
     * @param runEnd 이 뒤로는 브라우저 도구를 받지 않는 때. 실행 한도에서 답을 쓸 여유를 뺀 때다
     */
    public BrowserScopeRoot(boolean briefing, boolean limited, List<Web> services, Instant createdAt, Instant runEnd) {
        this.briefing = briefing;
        this.limited = limited;
        this.services = List.copyOf(services);
        this.createdAt = createdAt;
        this.runEnd = runEnd;
    }


    public boolean briefing() {
        return briefing;
    }


    public boolean limited() {
        return limited;
    }


    public List<Web> services() {
        return services;
    }


    public Instant createdAt() {
        return createdAt;
    }


    public Instant runEnd() {
        return runEnd;
    }


    /** 서비스 번호마다의 마감이다. 그 서비스의 첫 열기 시도 때 정한다. */
    public Map<String, Instant> deadlines() {
        return deadlines;
    }


    /** 서비스 번호마다의 결과다. 없는 번호는 읽지 못한 것이다. */
    public Map<String, Outcome> outcomes() {
        return outcomes;
    }


    /** 지금 읽는 서비스다. 아직 열지 않았으면 null 이다. */
    public Web current() {
        return current;
    }


    public void current(Web service) {
        this.current = service;
    }


    /** 지금 서비스의 화면을 마지막으로 연 때다. 열지 못했으면 null 이다. */
    public Instant openedAt() {
        return openedAt;
    }


    public void openedAt(Instant at) {
        this.openedAt = at;
    }
}
