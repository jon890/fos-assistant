package com.bifos.assistant.memory.taskknowledge.application;

import com.bifos.assistant.memory.application.dto.ConversationRef;
import com.bifos.assistant.memory.application.port.ConversationRefs;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryCapture;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.infra.repository.MemoryCaptureRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/** 사용자에게 열려 있는 원래 대화의 공개 번호만 돌려준다. */
@Component
@RequiredArgsConstructor
public class TaskKnowledgeOrigins {
    private final MemoryCaptureRepository captures;
    private final ConversationRefs conversations;


    public Map<Long, UUID> of(CurrentUser user, List<Memory> items) {
        if (items.isEmpty()) {
            return Map.of();
        }
        List<MemoryCapture> rows = captures.findByMemoryIdInAndUserIdAndKindAndUndoneAtIsNull(
            items.stream().map(Memory::id).toList(), user.id(), MemoryCaptureKind.CREATED).stream()
            .filter(row -> row.conversationId() != null).toList();
        if (rows.isEmpty()) {
            return Map.of();
        }
        Map<Long, ConversationRef> openable = conversations.openableBy(user.id(), rows.stream().map(MemoryCapture::conversationId).distinct().toList());
        Map<Long, UUID> links = new HashMap<>();
        for (MemoryCapture row : rows) {
            ConversationRef found = openable.get(row.conversationId());
            if (found != null && found.chatId() != null) {
                links.put(row.memoryId(), found.chatId());
            }
        }
        return links;
    }
}
