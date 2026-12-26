package com.bifos.assistant.mcp.tool.delegate.application.dto;

import java.util.List;

/** 이 대화에서 아직 끝나지 않은 일의 목록이다. */
public record WorkList(List<WorkState> works) {
}
