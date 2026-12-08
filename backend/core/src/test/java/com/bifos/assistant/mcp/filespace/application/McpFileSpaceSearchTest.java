package com.bifos.assistant.mcp.filespace.application;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

class McpFileSpaceSearchTest {

    @Test
    @DisplayName("제목이 없으면 화면의 목록과 같은 이름을 쓴다. index.html 은 폴더 이름, 만든 그림은 확장자를 뗀 이름, 그 밖은 파일 이름이다")
    void namesUntitledFilesLikeTheScreen() {
        assertThat(McpFileSpaceSearch.displayTitle("trip/plan/index.html", null)).isEqualTo("plan");
        assertThat(McpFileSpaceSearch.displayTitle("generated/창가의 고양이.png", " ")).isEqualTo("창가의 고양이");
        assertThat(McpFileSpaceSearch.displayTitle("reports/보고서.xlsx", null)).isEqualTo("보고서.xlsx");
        assertThat(McpFileSpaceSearch.displayTitle("index.html", null)).isEqualTo("index.html");
        assertThat(McpFileSpaceSearch.displayTitle("a.csv", " 11월 가계부 ")).isEqualTo("11월 가계부");
    }
}
