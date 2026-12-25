package com.bifos.assistant.mcp.tool.worktree.application.port;

import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeListQuery;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeToolResult;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.time.LocalDate;

/**
 * 비서가 요청자의 작업 보드(대기, 진행 중, 완료)를 읽는 길이다(docs/features/agent/work-tree/design.md 의 「조회 도구(PR1)」). 구현은 {@code worktree}
 * 가 갖고 mcp 는 worktree 를 import 하지 않는다. {@code mcp} 가 {@code connector} 보다 아래라서다.
 *
 * <p>요청자 본인의 작업만 읽는다. 남의 열쇠와 없는 열쇠는 같은 「찾지 못했다」 결과다. 실패는 예외가 아니라 결과의 {@code error} 와 까닭이다.
 */
public interface WorkTreeReads {

    WorkTreeToolResult list(CurrentUser user, WorkTreeListQuery query);


    /**
     * @param key 작업 열쇠
     * @param day 완료 작업의 끝난 날. 목록이 준 값이다. null 이면 최근 범위에서 찾는다
     * @param link 그 작업의 링크 하나. null 이면 단계와 링크 목록을 준다
     */
    WorkTreeToolResult read(CurrentUser user, String key, LocalDate day, String link);
}
