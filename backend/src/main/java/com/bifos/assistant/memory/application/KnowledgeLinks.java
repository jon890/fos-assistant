package com.bifos.assistant.memory.application;

import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.LinkedHashSet;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 지식 문서 본문의 {@code [[key]]} 링크를 그 실행이 읽을 수 있는 문서 번호로 푼다(docs/features/proactive/personal-knowledge/design.md 의
 * 「{@code memory_read} 의 링크 풀이」). 모델은 key 가 아니라 번호로 문서를 읽기 때문이다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class KnowledgeLinks {

    /** 본문에서 찾는 링크의 모양이다. key 는 문서 API 의 key 와 같은 모양이다. */
    static final Pattern LINK = Pattern.compile("\\[\\[([a-z0-9][a-z0-9-]{0,127})]]");
    /** 한 문서에서 푸는 링크 수의 상한이다. 넘는 링크는 줄을 붙이지 않는다. */
    static final int MAX_LINKS = 20;

    private final MemoryRepository memories;
    private final MemoryService memoryService;


    /**
     * 지식 문서면 본문 뒤에 붙일 「가리키는 문서」 줄을 낸다. key 마다 그 접근 범위의 {@code memory_read} 로 읽히는 요청자의 지식 문서면 번호와 제목을, 아니면
     * 「없음」 을 적는다. 지식 문서가 아니거나 링크가 없으면 빈 글이다.
     */
    public String appendixOf(CurrentUser user, MemoryAccess access, Memory document) {
        if (document.entryType() != MemoryEntryType.DOCUMENT || !MemoryCollection.KNOWLEDGE.key().equals(document.collection())) {
            return "";
        }
        Set<String> keys = new LinkedHashSet<>();
        Matcher matcher = LINK.matcher(document.content());
        while (matcher.find() && keys.size() < MAX_LINKS) {
            keys.add(matcher.group(1));
        }
        if (keys.isEmpty()) {
            return "";
        }
        StringBuilder text = new StringBuilder("\n\n가리키는 문서:");
        for (String key : keys) {
            Optional<Memory> target = memories
                .findByScopeAndOwnerUserIdAndCollectionAndDocumentKey(MemoryScope.USER, user.id(), MemoryCollection.KNOWLEDGE.key(), key)
                .filter(found -> found.readable() && memoryService.readableByTool(found, access));
            text.append("\n- [[").append(key).append("]] ")
                .append(target.map(found -> "번호 " + found.id() + ": " + found.title()).orElse("없음"));
        }
        return text.toString();
    }
}
