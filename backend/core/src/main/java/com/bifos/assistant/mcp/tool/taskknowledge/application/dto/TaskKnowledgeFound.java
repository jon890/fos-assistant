package com.bifos.assistant.mcp.tool.taskknowledge.application.dto;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * {@code task_knowledge_read} 의 결과다.
 *
 * @param topics 찾는 일이 없을 때 고를 수 있는 일의 이름. 찾았으면 null
 * @param sites 찾는 사이트가 없을 때 고를 수 있는 사이트. 찾았으면 null
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record TaskKnowledgeFound(List<? extends TaskKnowledgePiece> items, @Nullable List<String> topics, @Nullable List<Site> sites) {

    public static TaskKnowledgeFound of(TaskKnowledgePiece item) {
        return new TaskKnowledgeFound(List.of(item), null, null);
    }


    public static TaskKnowledgeFound none() {
        return new TaskKnowledgeFound(List.of(), null, null);
    }


    /** @param domains 공용 요령이 없는 사이트면 null */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Site(String site, String title, @Nullable List<String> domains) {
    }
}
