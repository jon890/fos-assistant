package com.bifos.assistant.memory.taskknowledge.application.dto;

import java.util.List;

public record PlaybookFileHistory(PlaybookFile file, List<PlaybookRevision> revisions) {
}
