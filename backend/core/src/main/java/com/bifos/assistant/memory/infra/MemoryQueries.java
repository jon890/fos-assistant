package com.bifos.assistant.memory.infra;

import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import java.util.Collection;
import java.util.List;
import java.util.Set;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.data.jpa.domain.Specification;

/**
 * Memory 를 고르는 조건이다. 모두 읽어 온 뒤 거르지 않고 데이터베이스가 고르게 한다.
 *
 * <p>검색을 붙일 때도 범위와 collection 과 민감도 조건은 이 자리의 것을 그대로 쓴다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class MemoryQueries {

    /** 이 사용자가 볼 수 있는 항목이다. USER 는 주인만, GROUP 은 같은 그룹이 본다. 상태와 종류는 거르지 않는다. */
    public static Specification<Memory> readableBy(Long userId, Long groupId) {
        return (root, query, builder) -> readable(root, builder, userId, groupId);
    }


    /**
     * 목록 API 는 볼 수 있는 기억, 요청자 자신의 받아들인 문서(지식 문서와 사람의 문서), 요청자 자신의 지식 문서 제안을 한 목록으로 낸다. 지우기 대기 줄, 대체된
     * 문서, 작업 지식은 내지 않는다.
     */
    public static Specification<Memory> listedFor(Long userId, Long groupId) {
        return (root, query, builder) -> builder.and(
            readable(root, builder, userId, groupId),
            notTaskKnowledge(root, builder),
            builder.or(
                builder.and(
                    builder.equal(root.get("entryType"), MemoryEntryType.MEMORY),
                    root.get("status").in(MemoryStatus.ACCEPTED, MemoryStatus.PROPOSED, MemoryStatus.REJECTED)),
                builder.and(
                    builder.equal(root.get("entryType"), MemoryEntryType.DOCUMENT),
                    builder.equal(root.get("scope"), MemoryScope.USER),
                    builder.equal(root.get("status"), MemoryStatus.ACCEPTED),
                    builder.isNull(root.get("supersededByMemoryId"))),
                builder.and(
                    builder.equal(root.get("entryType"), MemoryEntryType.DOCUMENT),
                    builder.equal(root.get("scope"), MemoryScope.USER),
                    builder.equal(root.get("status"), MemoryStatus.PROPOSED),
                    builder.equal(root.get("collection"), MemoryCollection.KNOWLEDGE.key()))));
    }


    /**
     * 에이전트의 실행에 실을 수 있는 항목이다.
     *
     * <p>볼 수 있는 항목 가운데 승인됐고, 출처 원문이 아니며, 대체되지 않았고, 꺼내는 방식이 맞는 것만 고른다. 대체됐다는 것은
     * {@code superseded_by_memory_id} 가 채워졌다는 뜻이다(ADR-20261202 / table-drop-steps). {@code collections} 가
     * null 이면 collection 을 거르지 않는다. 사용자가 자기 목록을 볼 때 쓴다.
     *
     * @param collections 에이전트가 받는 collection. null 이면 거르지 않는다
     */
    public static Specification<Memory> injectable(
        Long userId,
        Long groupId,
        MemoryRetrieval retrieval,
        Set<String> collections) {
        return (root, query, builder) -> {
            Predicate selected = builder.and(
                readable(root, builder, userId, groupId),
                notTaskKnowledge(root, builder),
                builder.equal(root.get("status"), MemoryStatus.ACCEPTED),
                builder.notEqual(root.get("entryType"), MemoryEntryType.SOURCE),
                builder.isNull(root.get("supersededByMemoryId")),
                builder.equal(root.get("retrieval"), retrieval));
            if (collections == null) {
                return selected;
            }
            return builder.and(selected, root.get("collection").in(collections));
        };
    }


    /**
     * 그 사용자의 쓰는 중(보관 아님)인 개인 맥락 주제 문서 가운데 그 collection 의 것이다. 꼴은 {@link com.bifos.assistant.memory.domain.MemoryTopics#personal}
     * 과 같다.
     *
     * @param collections 받는 collection. null 이면 거르지 않는다
     */
    public static Specification<Memory> activePersonalTopics(Long userId, Set<String> collections) {
        return activePersonalTopicsOf(List.of(userId), collections);
    }


    /**
     * 그 사용자들의 쓰는 중인 개인 맥락 주제 문서다. 정비 작업이 규칙을 돌릴 문서를 고른다.
     *
     * @param userIds 주인. null 이면 모든 사용자다
     * @param collections 받는 collection. null 이면 거르지 않는다
     */
    public static Specification<Memory> activePersonalTopicsOf(Collection<Long> userIds, Set<String> collections) {
        return (root, query, builder) -> builder.and(
            collections == null ? builder.conjunction() : root.get("collection").in(collections),
            builder.equal(root.get("scope"), MemoryScope.USER),
            userIds == null ? builder.isNotNull(root.get("ownerUserId")) : root.get("ownerUserId").in(userIds),
            builder.equal(root.get("status"), MemoryStatus.ACCEPTED),
            builder.isNull(root.get("supersededByMemoryId")),
            builder.notEqual(root.get("retrieval"), MemoryRetrieval.ARCHIVE),
            notTaskKnowledge(root, builder),
            root.get("entryType").in(MemoryEntryType.MEMORY, MemoryEntryType.DOCUMENT));
    }


    /** 이어서 할 일 습관 문서가 아닌 줄이다. 하루 정리가 볼 것이 있는지 정할 때 쓴다. */
    public static Specification<Memory> exceptNextStepHabits() {
        return (root, query, builder) -> builder.or(
            builder.isNull(root.get("documentKey")),
            builder.notLike(root.get("documentKey"), MemoryTopics.NEXT_STEP_KEY_PREFIX + "%"));
    }


    static final String NOT_NEXT_STEP_HABIT = " and (m.documentKey is null or m.documentKey not like '" + MemoryTopics.NEXT_STEP_KEY_PREFIX + "%')";
    static final String NOT_TASK_KNOWLEDGE = " and m.collection <> '" + MemoryCollection.TASK_KNOWLEDGE + "'";


    /** 일반 기억과 도구 전용 문서를 나눈다. */
    public static boolean notTaskKnowledge(Memory memory) {
        return !MemoryCollection.TASK_KNOWLEDGE.equals(memory.collection());
    }


    private static Predicate notTaskKnowledge(Root<Memory> root, CriteriaBuilder builder) {
        return builder.notEqual(root.get("collection"), MemoryCollection.TASK_KNOWLEDGE);
    }


    private static Predicate readable(Root<Memory> root, CriteriaBuilder builder, Long userId, Long groupId) {
        Predicate own = builder.and(
            builder.equal(root.get("scope"), MemoryScope.USER), builder.equal(root.get("ownerUserId"), userId));
        if (groupId == null) {
            return own;
        }
        Predicate shared = builder.and(
            builder.equal(root.get("scope"), MemoryScope.GROUP), builder.equal(root.get("groupId"), groupId));
        return builder.or(own, shared);
    }
}
