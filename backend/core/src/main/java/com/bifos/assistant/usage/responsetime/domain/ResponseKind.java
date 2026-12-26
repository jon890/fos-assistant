package com.bifos.assistant.usage.responsetime.domain;

import com.bifos.assistant.shared.domain.type.McpToolName;
import java.util.Collection;
import java.util.Set;

/**
 * 사람이 기다린 대화 turn 의 일 종류다. 맡긴 큰 작업, 브라우저 일, 도구를 쓰는 답, 짧은 대화 순서로 먼저 걸리는 쪽이다(응답 시간 추이 스펙 REQ2,
 * DECISION3, DECISION20).
 */
public enum ResponseKind {
    DELEGATED,
    BROWSER,
    TOOL,
    CHAT;


    /** 페이지를 다루지 않는 브라우저 도구다. 탭 목록, 탭 닫기, 브라우저 차례 기다리기는 웹 페이지를 열거나 읽지 않는다. */
    private static final Set<String> NOT_PAGE = Set.of("browser_tabs", "browser_tab_close", McpToolName.BROWSER_TURN_WAIT.wire());


    /**
     * 실행의 관측 사실로 종류를 정한다.
     *
     * @param delegated 그 실행이 다른 에이전트나 하위 에이전트에 맡겼다
     * @param calledTools 실제로 부른 도구 이름. 막힌 호출은 부르는 쪽이 뺀다
     * @param usedTools 막힌 호출을 포함해 도구 줄이 하나라도 있었다
     */
    public static ResponseKind of(boolean delegated, Collection<String> calledTools, boolean usedTools) {
        if (delegated) {
            return DELEGATED;
        }
        if (calledTools.stream().anyMatch(ResponseKind::pageTool)) {
            return BROWSER;
        }
        return usedTools || !calledTools.isEmpty() ? TOOL : CHAT;
    }


    /**
     * 웹 페이지를 열고 읽고 조작하는 브라우저 도구인가. Control Plane 의 브라우저 도구와 Hermes 내장 {@code browser} toolset 의 도구가 {@code browser_}
     * 로 시작한다. 붙은 서버의 등록 이름({@code mcp__<서버>__<도구>})은 끝 이름으로 본다. 웹 검색과 주소 하나의 내용 가져오기는 브라우저가 아니다.
     */
    public static boolean pageTool(String name) {
        if (name == null || name.isBlank()) {
            return false;
        }
        int separator = name.lastIndexOf("__");
        String base = separator < 0 ? name : name.substring(separator + 2);
        return base.startsWith("browser_") && !NOT_PAGE.contains(base);
    }
}
