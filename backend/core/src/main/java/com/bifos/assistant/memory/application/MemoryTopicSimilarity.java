package com.bifos.assistant.memory.application;

import com.bifos.assistant.memory.application.dto.MemoryAccess;
import com.bifos.assistant.memory.application.dto.RelevanceCandidate;
import com.bifos.assistant.memory.application.dto.RelevanceScore;
import com.bifos.assistant.memory.application.dto.SimilarTopic;
import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.infra.MemoryQueries;
import com.bifos.assistant.memory.infra.MemoryRepository;
import com.bifos.assistant.memory.profilehold.application.MemoryExecutionReads;
import com.bifos.assistant.shared.auth.CurrentUser;
import java.util.ArrayList;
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

    /**
     * 사용자 프로필 칸마다의 고정 설명 글이다. 새 글이 이 설명과 비슷하면 기억 대신 {@code user_profile_update} 로 쓰게 돌려보낸다
     * (docs/features/memory/user-profile/design.md 의 「기억 저장 기준의 변경(PR1)」). 키는 프로필 칸 키다.
     */
    static final Map<String, String> PROFILE_FIELDS = Map.of(
        "name", "호칭 부를 이름 나를 부르는 이름 이름으로 불러 라고 불러 라고 불러줘 님이라고 불러 사용자 호칭 별명",
        "tone", "말투 반말 존댓말 반말로 해 존댓말로 해 짧게 답해 자세히 답해 답변 길이 말투 선호",
        "place", "사는 곳 사는 지역 거주지 살고 있다 산다 이사했다 시간대 타임존 사는 동네 사는 도시",
        "dates", "내 생일 나의 생일 생일은 생일 기념일 결혼기념일 우리 기념일 생년월일",
        "work", "직업 회사 다니는 회사 직장 재직 중 지금 회사 이직했다 하는 일 직무 현재 경력");
    /** 가상 후보의 번호 앞자리다. 실제 기억 번호와 겹치지 않게 음수를 쓴다. */
    private static final List<String> PROFILE_KEYS = List.of("name", "tone", "place", "dates", "work");

    private final MemoryRepository memories;
    private final MemoryRelevance relevance;
    private final MemoryExecutionReads executionReads;


    /** 새 글의 주제와 요약(없으면 본문 앞 200자)을 이은 질의다. 질의 벡터도 이 글로 만든다. */
    public static String queryOf(String title, String summary, String content) {
        String rest = summary == null || summary.isBlank() ? head(content) : summary;
        return (title + " " + rest).strip();
    }


    /**
     * 새 글과 관련 있다고 나온 문서를 점수 순으로 낸다. 그 실행이 받는 collection 이 없으면 빈 목록이다. 제목과 본문이 똑같은 문서가 있으면 빈 목록이다. 그
     * 저장은 같은 글로 알아보고 「이미 기억하고 있다」 로 답하므로 돌려보내지 않는다.
     *
     * <p>이어서 할 일 습관 문서(key 가 {@code next-step-})와 다른 글은 낱말이 같아도 쓰임이 달라 서로 후보가 되지 않는다. 새 글이 습관 문서면 습관
     * 문서하고만 비교한다. 예매와 딸린 기록의 묶음(key 가 {@code linked-record-})도 묶음하고만 비교한다. 나머지 글은 둘을 뺀 것하고만 비교한다.
     *
     * @param documentKey 새 글의 key. 기억처럼 key 를 받지 않는 글은 null 이다
     * @param queryVector {@link #queryOf} 의 질의 벡터. 트랜잭션 밖에서 만든다. 비어 있으면 키워드 점수만 쓴다
     */
    public List<SimilarTopic> similarTo(
        CurrentUser user, MemoryAccess access, String documentKey, String title, String summary, String content, Optional<float[]> queryVector) {
        String query = queryOf(title, summary, content);
        if (access.isEmpty() || query.isBlank()) {
            return List.of();
        }
        // 후보도 실행용 읽기를 지난다. 돌려보낼 때 보이는 제목에 가린 칸 조각이 나오지 않게 한다
        List<Memory> candidates = executionReads.forExecution(memories.findAll(
            MemoryQueries.activePersonalTopics(user.id(), access.unrestricted() ? null : access.collections()), Sort.by("id"))
            .stream()
            .filter(memory -> memory.readable() && access.allows(memory))
            .filter(memory -> MemoryTopics.nextStepHabit(memory.documentKey()) == MemoryTopics.nextStepHabit(documentKey)
                && MemoryTopics.linkedRecord(memory.documentKey()) == MemoryTopics.linkedRecord(documentKey))
            .toList(), access.personalOnly());
        if (candidates.isEmpty() || candidates.stream().anyMatch(memory -> memory.title().equals(title) && memory.content().equals(content))) {
            return List.of();
        }
        Map<Long, Memory> byId = candidates.stream().collect(Collectors.toMap(Memory::id, Function.identity()));
        List<RelevanceCandidate> scored = candidates.stream()
            .map(memory -> new RelevanceCandidate(
                memory.id(), memory.title(), memory.content(), memory.scope(), memory.stored().ownerId(), memory.heldView()))
            .toList();
        return relevance.score(query, queryVector, scored).ranked().stream()
            .map(RelevanceScore::memoryId)
            .map(byId::get)
            .map(memory -> new SimilarTopic(memory.id(), memory.title(), memory.collection(), memory.entryType() == MemoryEntryType.DOCUMENT))
            .toList();
    }


    /**
     * 새 글과 비슷한 사용자 프로필 칸의 키를 점수 순으로 낸다. 점수와 기준값은 지금 검색의 키워드 점수를 쓴다. 칸 설명에는 임베딩이 없어 의미 점수를 매기지
     * 않는다. 질의가 비면 빈 목록이다.
     */
    public List<String> profileFieldsLike(String title, String summary, String content) {
        String query = queryOf(title, summary, content);
        if (query.isBlank()) {
            return List.of();
        }
        List<RelevanceCandidate> fields = new ArrayList<>();
        for (int i = 0; i < PROFILE_KEYS.size(); i++) {
            String key = PROFILE_KEYS.get(i);
            fields.add(new RelevanceCandidate(-(i + 1L), key, PROFILE_FIELDS.get(key), null, null));
        }
        return relevance.score(query, Optional.empty(), fields).ranked().stream()
            .map(score -> PROFILE_KEYS.get((int)(-score.memoryId() - 1)))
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
