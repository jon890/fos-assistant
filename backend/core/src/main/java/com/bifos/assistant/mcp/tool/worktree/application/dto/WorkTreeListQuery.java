package com.bifos.assistant.mcp.tool.worktree.application.dto;

import java.time.LocalDate;

/**
 * {@code work_tree_list} 의 인자다. 모양만 확인한 값이고 범위의 뜻(오늘 뒤인지, 폭이 상한 안인지)은 구현이 본다.
 *
 * @param column {@code waiting}, {@code running}, {@code finished}. null 이면 모두
 * @param query 제목에 든 글. null 이면 거르지 않는다
 * @param from 완료 작업 범위의 첫 날. null 이면 기본 범위
 * @param to 완료 작업 범위의 끝 날. null 이면 오늘
 */
public record WorkTreeListQuery(String column, String query, LocalDate from, LocalDate to) {
}
