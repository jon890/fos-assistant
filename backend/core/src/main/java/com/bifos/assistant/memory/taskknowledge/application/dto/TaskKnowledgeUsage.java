package com.bifos.assistant.memory.taskknowledge.application.dto;

import com.bifos.assistant.memory.taskknowledge.domain.PlaybookReadRef;
import java.util.List;

public record TaskKnowledgeUsage(int changed, List<PlaybookReadRef> blocked) {
}
