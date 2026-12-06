package com.bifos.assistant.memory.application;

import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.RelevanceCandidate;
import com.bifos.assistant.memory.application.dto.RelevanceScore;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.infra.MemoryQueries;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 새 주제 문서를 만들기 전에 같은 사용자의 비슷한 쓰는 중 주제 문서를 찾는다. 규칙은 {@code docs/features/memory/memory-capture-rules/design.md} 의
 * 「비슷한 주제 막기(PR2)」 가 갖는다.
 *
 * <p>점수와 기준값은 지금 검색의 {@link MemoryRelevance} 를 그대로 쓴다. 잘못 돌려보내도 모델이 한 번 더 부를 뿐이라 새 모델 호출을 더하지 않는다(설계
 * DECISION13). 후보는 그 실행이 받는 collection 의 기억과 개인 지식 문서를 함께 본다. 같은 주제가 두 도구로 갈리지 않게 하려는 것이다.
 */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class MemoryTopicSimilarity {

    /** 질의에 넣는 본문 앞부분의 길이다. 요약이 없을 때만 쓴다. */
    static final int CONTENT_HEAD = 200;

    private final MemoryRepository memories;
    private final MemoryRelevance relevance;


    /** 비슷한 주제로 걸린 문서 하나다. 도구 결과에 번호와 주제, collection 만 보인다. */
    public record SimilarTopic(Long id, String title, String collection) {
    }


    /** 새 글의 주제와 요약(없으면 본문 앞 200자)을 이은 질의다. 질의 벡터도 이 글로 만든다. */
    public static String queryOf(String title, String summary, String content) {
        String rest = summary == null || summary.isBlank() ? head(content) : summary;
        return (title + " " + rest).strip();
    }


    /**
     * 새 글과 관련 있다고 나온 문서를 점수 순으로 낸다. 그 실행이 받는 collection 이 없으면 빈 목록이다. 제목과 본문이 똑같은 문서가 있으면 빈 목록이다. 그
     * 저장은 같은 글로 알아보고 「이미 기억하고 있다」 로 답하므로 돌려보내지 않는다.
     *
     * @param queryVector {@link #queryOf} 의 질의 벡터. 트랜잭션 밖에서 만든다. 비어 있으면 키워드 점수만 쓴다
     */
    public List<SimilarTopic> similarTo(
        CurrentUser user, MemoryAccess access, String title, String summary, String content, Optional<float[]> queryVector) {
        String query = queryOf(title, summary, content);
        if (access.isEmpty() || query.isBlank()) {
            return List.of();
        }
        List<Memory> candidates = memories.findAll(
                MemoryQueries.activePersonalTopics(user.id(), access.unrestricted() ? null : access.collections()), Sort.by("id"))
            .stream()
            .filter(Memory::readable)
            .toList();
        if (candidates.isEmpty() || candidates.stream().anyMatch(memory -> memory.title().equals(title) && memory.content().equals(content))) {
            return List.of();
        }
        Map<Long, Memory> byId = candidates.stream().collect(Collectors.toMap(Memory::id, Function.identity()));
        List<RelevanceCandidate> scored = candidates.stream()
            .map(memory -> new RelevanceCandidate(memory.id(), memory.title(), memory.content(), memory.scope(), memory.stored().ownerId()))
            .toList();
        return relevance.score(query, queryVector, scored).ranked().stream()
            .map(RelevanceScore::memoryId)
            .map(byId::get)
            .map(memory -> new SimilarTopic(memory.id(), memory.title(), memory.collection()))
            .toList();
    }


    private static String head(String content) {
        if (content == null) {
            return "";
        }
        int end = content.offsetByCodePoints(0, Math.min(CONTENT_HEAD, content.codePointCount(0, content.length())));
        return content.substring(0, end);
    }
}
