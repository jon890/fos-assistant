package com.bifos.assistant.mcp.tool.knowledge.application.support;

import com.bifos.assistant.shared.util.ToolFailureText;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/** 지식 문서를 쓰는 도구와 보관하는 도구가 함께 쓰는 실패 글이다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class KnowledgeFailures {
    public static final ToolFailureText ENCRYPTION_UNAVAILABLE = ToolFailureText.askUser("지금은 지식 문서를 저장할 수 없다.");
    public static final ToolFailureText DAILY_LIMIT = ToolFailureText.askUser("오늘 정리의 상한에 닿았다. 남은 합치기와 보관은 다음 날 이어서 한다.");
}
