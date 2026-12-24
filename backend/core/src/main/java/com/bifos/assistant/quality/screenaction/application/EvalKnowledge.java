package com.bifos.assistant.quality.screenaction.application;

import com.bifos.assistant.memory.application.MemoryCaptureService;
import com.bifos.assistant.memory.application.dto.CapturedMemory;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.taskknowledge.application.TaskKnowledge;
import com.bifos.assistant.memory.taskknowledge.domain.TaskOverlay;
import com.bifos.assistant.quality.expect.domain.KnowledgeLeft;
import com.bifos.assistant.quality.expect.domain.KnowledgeLeft.SiteOverlay;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 문항 뒤 평가 사용자의 저장된 줄에서 작업 지식을 읽는다. 비서의 답이 아니라 실제로 남은 것을 본다. */
@Component
@RequiredArgsConstructor
public class EvalKnowledge {
    private final TaskKnowledge knowledge;
    private final MemoryCaptureService captures;


    public KnowledgeLeft left(CurrentUser user, Long conversationId) {
        List<Memory> items = knowledge.owned(user).stream().filter(item -> item.retrieval() != MemoryRetrieval.ARCHIVE && item.readable()).toList();
        Set<Long> captured = captures.capturesOf(user, conversationId).stream().map(CapturedMemory::capture).map(MemoryCapture::memoryId)
            .collect(Collectors.toSet());
        return new KnowledgeLeft(items.stream().filter(item -> TaskKnowledge.siteOf(item) != null)
            .map(item -> new SiteOverlay(TaskKnowledge.siteOf(item), TaskOverlay.parse(item.content()).lines())).toList(),
            items.stream().filter(item -> TaskKnowledge.siteOf(item) == null && captured.contains(item.id())).count());
    }
}
