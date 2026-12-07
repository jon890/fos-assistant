package com.bifos.assistant.memory.taskknowledge.application.dto;

import java.util.List;

/** 공용 사이트 이름과 편집 화면에서 열 수 있는 파일 경로다. {@code common} 은 사이트가 아닌 브라우저 공통 요령이다. */
public record PlaybookSiteSummary(String site, String title, boolean common, List<String> paths) {
}
