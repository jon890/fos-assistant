package com.bifos.assistant.mcp.tool.contentdraft.application.dto;

import com.bifos.assistant.mcp.registry.domain.ToolField;
import java.util.UUID;

public record ContentDraftSaveArguments(@ToolField(pattern = ToolField.LOWER_UUID) UUID snapshotId) {
}
