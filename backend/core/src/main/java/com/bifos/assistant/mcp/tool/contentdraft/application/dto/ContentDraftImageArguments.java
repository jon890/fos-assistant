package com.bifos.assistant.mcp.tool.contentdraft.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;

/**
 * 그림 제목 하나만 받는다. 대화와 사용자는 서명한 호출 맥락이 정한다(ADR-20261120 / generated-image-draft).
 *
 * @param title 제목은 60자로 정하지만 뒤에 붙는 번호와 여유를 둔다
 */
public record ContentDraftImageArguments(@ToolField(minLength = 1, maxLength = 200) String title) {
}
