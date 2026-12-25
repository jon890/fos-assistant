package com.bifos.assistant.mcp.tool.worktree.application.port;

import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeListArguments;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeReadArguments;
import com.bifos.assistant.mcp.tool.worktree.application.dto.WorkTreeReply;
import com.bifos.assistant.shared.auth.CurrentUser;

/**
 * 비서가 요청자의 작업 보드(대기, 진행 중, 완료)를 읽는 길이다(docs/features/agent/work-tree/design.md 의 「조회 도구(PR1)」). 구현은 {@code worktree}
 * 가 갖고 mcp 는 worktree 를 import 하지 않는다. {@code mcp} 가 {@code connector} 보다 아래라서다.
 *
 * <p>요청자 본인의 작업만 읽는다. 남의 열쇠와 없는 열쇠는 같은 「찾지 못했다」 결과다. 실패는 예외가 아니라 {@code WorkTreeFailure} 다.
 */
public interface WorkTreeReads {

    WorkTreeReply list(CurrentUser user, WorkTreeListArguments arguments);


    WorkTreeReply read(CurrentUser user, WorkTreeReadArguments arguments);
}
