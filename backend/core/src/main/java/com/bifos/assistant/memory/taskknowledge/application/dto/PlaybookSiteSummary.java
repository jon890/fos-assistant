package com.bifos.assistant.memory.taskknowledge.application.dto;

import java.util.List;

/** 공용 사이트 이름과 편집 화면에서 열 수 있는 파일 경로다. */
public record PlaybookSiteSummary(String site, String title, List<String> paths) {
}
