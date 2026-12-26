package com.bifos.assistant.mcp.tool.taskknowledge.application.dto;

import com.bifos.assistant.memory.taskknowledge.domain.TaskOverlay;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** 작업 지식 쓰기 한 번이 남기는 것이다. 준 칸에 따라 셋 가운데 하나다. */
public sealed interface TaskKnowledgeWrite {

    /** 사이트와 상관없는 요령을 새로 남긴다. */
    record Topic(String topic, String title, String content) implements TaskKnowledgeWrite {
    }

    /** 읽은 요령의 본문을 바꾼다. */
    record Revision(long itemId, int expectedRevision, String content) implements TaskKnowledgeWrite {
    }

    /**
     * 사이트의 절에 overlay 나 공용 제안을 남긴다. 둘 가운데 하나는 있다.
     *
     * @param overlay 그 절의 줄 전체. 빈 목록이면 보관한다
     * @param includesUnverified 제안에 화면에서 직접 확인하지 않은 내용이 들어 있는가. 비서가 알리지 않았으면 null 이다
     * @param expectedRevision 고칠 overlay 의 읽은 버전
     */
    record Site(String site, String section, @Nullable List<TaskOverlay.Line> overlay, @Nullable String proposal, @Nullable Boolean includesUnverified,
        @Nullable Integer expectedRevision) implements TaskKnowledgeWrite {
    }
}
