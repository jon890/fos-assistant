package com.bifos.assistant.mcp.application;

import com.bifos.assistant.mcp.tool.memory.application.McpMemoryRemember;
import com.bifos.assistant.mcp.tool.knowledge.application.McpKnowledgeTools;
import com.bifos.assistant.memory.taskknowledge.application.TaskOverlayRules;
import com.bifos.assistant.memory.taskknowledge.config.TaskOverlayProperties;
import static org.assertj.core.api.Assertions.assertThat;

import com.bifos.assistant.mcp.application.dto.McpToolDeclaration;
import com.bifos.assistant.mcp.tool.taskknowledge.application.McpTaskKnowledgeWrites;
import java.util.List;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** 지식 문서와 작업 지식 쓰기 도구 설명이 본문 형식과 예시를 말하는지 본다. 기억 한 줄 요약에는 적용하지 않는다. */
class KnowledgeDocumentFormatToolTest {

    @Test
    @DisplayName("지식 문서와 작업 지식 쓰기 설명은 짧은 Markdown 본문 형식과 예시를 말한다")
    void writeDescriptionsStateMarkdownShape() {
        String knowledge = TestToolCatalogs.registry().find(McpKnowledgeTools.WRITE).orElseThrow().description();
        String taskKnowledge = description(
            new McpTaskKnowledgeWrites(null, null, null, null, null, new TaskOverlayRules(new TaskOverlayProperties(5, 30, 120)), null, null, null, null, null, null).declarations(), McpTaskKnowledgeWrites.WRITE);

        assertThat(knowledge)
            .contains("content 는 Markdown 문서다", "문서 안 요약", "summary 칸의 매 대화 요약과 다르다", "## 일정", "1월 15일에 이사한다")
            .contains("항목 하나에 정보 하나", "가운뎃점", "번호 목록", "옛 사실은 빠뜨리지 않는다")
            .as("예시의 줄바꿈이 모델에게 그대로 간다").contains("예:\n1월 이사\n\n## 일정\n- 1월 15일");
        assertThat(taskKnowledge)
            .contains("content 는 Markdown 문서다", "## 신청", "사내 포털에서 신청한다", "항목 하나에 정보 하나", "가운뎃점", "번호 목록")
            .contains("기존 요령을 고칠 때도 이 형식으로 다시 쓴다", "옛 사실은 빠뜨리지 않는다");
    }


    @Test
    @DisplayName("지식 문서 쓰기 지시문은 기억 저장 도구와 같은 종류 규칙과 저장 결과 규칙을 담는다")
    void knowledgeSharesRulesWithMemoryRemember() {
        String knowledge = TestToolCatalogs.registry().find(McpKnowledgeTools.WRITE).orElseThrow().description();
        String memory = TestToolCatalogs.registry().find(McpMemoryRemember.NAME).orElseThrow().description();

        assertThat(knowledge)
            .contains(between(memory, "커리어(경력, 역할 선호", "내용을 저장했다고 하지 않는다."))
            .contains(between(memory, "첫 줄이 saved=true 인 결과", "저장한 항목을 답에 한 줄씩 알린다."));
    }


    @Test
    @DisplayName("기억 한 줄 요약 설명에는 지식 문서 본문 형식을 넣지 않는다")
    void rememberSummarySkipsDocumentShape() {
        assertThat(TestToolCatalogs.registry().find(McpMemoryRemember.NAME).orElseThrow().description())
            .doesNotContain("항목 하나에 정보 하나", "## 일정", "## 짧은 절");
    }


    private static String between(String text, String first, String last) {
        assertThat(text).contains(first, last);
        return text.substring(text.indexOf(first), text.indexOf(last) + last.length());
    }


    private static String description(List<McpToolDeclaration> declarations, String name) {
        return declarations.stream().filter(tool -> name.equals(tool.name())).map(McpToolDeclaration::description).findFirst().orElseThrow();
    }
}
