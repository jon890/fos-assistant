package com.bifos.assistant.memory.presentation;

import com.bifos.assistant.memory.application.MemoryProvenanceLinks;
import com.bifos.assistant.memory.application.dto.KnowledgeProposal;
import com.bifos.assistant.memory.application.dto.MemorySource;
import com.bifos.assistant.memory.application.dto.ProvenanceLink;
import com.bifos.assistant.memory.application.dto.UndoableMerge;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.domain.MemoryProvenance;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryRevision;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.profilehold.application.MemoryExecutionReads;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold;
import com.bifos.assistant.shared.contract.memory.CollectionView;
import com.bifos.assistant.shared.contract.memory.DocumentSummaryView;
import com.bifos.assistant.shared.contract.memory.DocumentView;
import com.bifos.assistant.shared.contract.memory.ForgetByProvenanceView;
import com.bifos.assistant.shared.contract.memory.ForgetProvenanceKind;
import com.bifos.assistant.shared.contract.memory.MemoryEntryTypeView;
import com.bifos.assistant.shared.contract.memory.MemoryListKind;
import com.bifos.assistant.shared.contract.memory.MemoryListState;
import com.bifos.assistant.shared.contract.memory.MemoryScopeView;
import com.bifos.assistant.shared.contract.memory.MemoryView;
import com.bifos.assistant.shared.contract.memory.MergeView;
import com.bifos.assistant.shared.contract.memory.ProfileMovingView;
import com.bifos.assistant.shared.contract.memory.ProvenanceKind;
import com.bifos.assistant.shared.contract.memory.ProvenanceView;
import com.bifos.assistant.shared.contract.memory.RevisionView;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

/**
 * 기억 화면에 보내는 응답을 채운다. 응답의 모양은 계약({@code contracts/control-plane/memory/memory.yaml})에서 만든 record 가 갖고, 여기는 칸에 무엇을 넣는지만 갖는다.
 */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class MemoryViews {

    /** 한 항목만 돌려주는 응답이다. 목록을 조회할 때만 판정하는 칸은 거짓과 null 이고 출처는 표시만 낸다. */
    static MemoryView memory(Memory memory) {
        return memory(memory, false, null, null, MemoryProvenanceLinks.unlinked(memory), null, null);
    }


    /**
     * 화면에 보내는 Memory 한 줄이다.
     *
     * <p>{@code omittedFromContext} 는 지금 조립하면 자리가 없어 실리지 않을 항목이라는 뜻이다.
     * 본문이 상한을 넘거나 앞선 항목들이 자리를 다 쓴 경우가 여기 해당한다. 목록을 조회할 때만 판정한다.
     *
     * <p>{@code source} 는 에이전트가 남긴 기억의 출처다. 목록을 조회할 때만 채우고 뜻은 {@link MemorySource} 가 갖는다.
     *
     * <p>풀지 못한 줄은 {@code unreadable} 이 참이고 제목은 「읽지 못함」, 본문과 요약은 빈 글이다. 화면은 고치기를 막는다
     * (ADR-20261103 / memory-encryption).
     *
     * <p>{@code kind}, {@code state}, {@code key}, {@code summary}, {@code collection}, {@code merge} 는 한 목록으로 그리는 칸이다. 뜻은
     * {@code docs/features/memory/memory-capture-rules/design.md} 의 「목록, 이력, 보관 API」 가 갖는다. {@code merge} 는 그 항목이 아직 되돌릴 수 있는
     * 합치기로 만든 새 문서일 때만 채운다.
     *
     * <p>{@code hold} 는 사용자 프로필로 옮기는 중인 기억의 가림이다. 본문은 가림과 상관없이 원문이다(스펙 DECISION36).
     */
    static MemoryView memory(
        Memory memory,
        boolean omittedFromContext,
        MemorySource source,
        KnowledgeProposal proposal,
        List<ProvenanceLink> provenance,
        UndoableMerge merge,
        MemoryProfileHold hold) {
        return new MemoryView(
            memory.id(),
            scope(memory.scope()),
            memory.ownerUserId(),
            memory.groupId(),
            memory.title(),
            memory.readable() ? memory.content() : "",
            memory.alwaysInject(),
            memory.status().name(),
            memory.proposedByExecutionId(),
            memory.acceptedByUserId(),
            memory.acceptedAt(),
            memory.createdAt(),
            memory.updatedAt(),
            omittedFromContext,
            source == null ? null : source.agentName(),
            source != null && source.agentDeleted(),
            !memory.readable(),
            proposal == null ? null : proposal.kind().name(),
            proposal == null ? null : proposal.targetId(),
            provenance(provenance),
            memory.revision(),
            kindOf(memory),
            memory.entryType() == MemoryEntryType.DOCUMENT ? MemoryEntryTypeView.DOCUMENT : MemoryEntryTypeView.MEMORY,
            memory.retrieval() == MemoryRetrieval.ARCHIVE ? MemoryListState.ARCHIVED : MemoryListState.ACTIVE,
            memory.documentKey(),
            memory.readable() ? memory.summary() : "",
            memory.collection(),
            merge == null ? null : new MergeView(merge.captureId(), merge.count(), merge.until(), merge.replacedKeys()),
            hold == null ? null : new ProfileMovingView(List.copyOf(hold.heldFields()), MemoryExecutionReads.dropped(memory, hold)));
    }


    /** 지우거나 되돌린 번호와 그 수다. */
    static ForgetByProvenanceView forgotten(List<Long> ids) {
        return new ForgetByProvenanceView(ids, ids.size());
    }


    /** 버전 하나다. 지운 버전은 제목, 요약, 본문 없이 {@code erased} 와 지운 때만 낸다. {@code reason} 은 적힌 까닭이 없으면 바뀐 종류다. */
    static RevisionView revision(MemoryRevision revision) {
        String reason = revision.reason() == null ? revision.changeType().name() : revision.reason();
        if (revision.erasedAt() != null) {
            return new RevisionView(revision.id().revision(), revision.changedAt(), reason, null, null, null, true, revision.erasedAt());
        }
        return new RevisionView(revision.id().revision(), revision.changedAt(), reason, revision.title(), revision.summary(),
            revision.content(), false, null);
    }


    /** 출처 표시다. 뜻은 {@link ProvenanceLink} 가 갖는다. 개인 요령 화면도 같은 표시를 쓴다. */
    public static List<ProvenanceView> provenance(List<ProvenanceLink> links) {
        if (links == null) {
            return List.of();
        }
        return links.stream()
            .map(link -> new ProvenanceView(kind(link.kind()), link.at(), link.chatId(), link.executionId()))
            .toList();
    }


    /** 문서 목록의 한 줄이다. 본문을 넣지 않고 출처는 표시만 낸다. */
    static DocumentSummaryView documentSummary(Memory memory) {
        return documentSummary(memory, MemoryProvenanceLinks.unlinked(memory));
    }


    /** 문서 목록의 한 줄이다. 출처 표시의 대화 링크는 목록을 조회할 때만 푼다. */
    static DocumentSummaryView documentSummary(Memory memory, List<ProvenanceLink> provenance) {
        return new DocumentSummaryView(
            memory.id(),
            memory.collection(),
            memory.documentKey(),
            memory.title(),
            memory.revision(),
            memory.updatedAt(),
            memory.retrieval() == MemoryRetrieval.ARCHIVE,
            provenance(provenance));
    }


    /** 문서 하나다. 본문은 평문이다. */
    static DocumentView document(Memory memory, String content) {
        return new DocumentView(
            memory.id(),
            memory.collection(),
            memory.documentKey(),
            memory.title(),
            memory.revision(),
            memory.updatedAt(),
            memory.retrieval() == MemoryRetrieval.ARCHIVE,
            content);
    }


    static CollectionView collection(MemoryCollection collection) {
        return new CollectionView(collection.key(), collection.displayName());
    }


    /**
     * 기억의 범위를 화면에 보내는 값으로 바꾼다. 이름 문자열로 바꾸지 않고 값마다 적어, 도메인에 범위가 늘면 컴파일이 여기서 멈춘다.
     * 서비스 공용 범위는 사용자가 읽는 목록에 오르지 않으므로 화면에 보내는 값이 없다.
     */
    public static MemoryScopeView scope(MemoryScope scope) {
        return switch (scope) {
            case USER -> MemoryScopeView.USER;
            case GROUP -> MemoryScopeView.GROUP;
            case SERVICE -> throw new IllegalStateException("a service scope memory has no screen view");
        };
    }


    /** 화면이 고른 범위를 도메인 값으로 바꾼다. 범위를 보내지 않았으면 null 이고 만들기가 거절한다. */
    static MemoryScope scope(MemoryScopeView scope) {
        if (scope == null) {
            return null;
        }
        return switch (scope) {
            case USER -> MemoryScope.USER;
            case GROUP -> MemoryScope.GROUP;
        };
    }


    /** 화면이 고른 출처 표시를 도메인 값으로 바꾼다. 사람이 고르는 표시는 바깥 글과 사람이 묻지 않은 실행 둘이다. */
    static MemoryProvenance.Kind kind(ForgetProvenanceKind kind) {
        return switch (kind) {
            case EXTERNAL -> MemoryProvenance.Kind.EXTERNAL;
            case UNATTENDED -> MemoryProvenance.Kind.UNATTENDED;
        };
    }


    private static ProvenanceKind kind(MemoryProvenance.Kind kind) {
        return switch (kind) {
            case EXTERNAL -> ProvenanceKind.EXTERNAL;
            case UNATTENDED -> ProvenanceKind.UNATTENDED;
            case CLEANUP -> ProvenanceKind.CLEANUP;
        };
    }


    /** 그룹 기억, 항상 싣는 항목, 주제 문서 범위 밖의 문서, 나머지(개인 맥락 주제 문서와 남은 제안) 순으로 정한다. */
    private static MemoryListKind kindOf(Memory memory) {
        if (memory.scope() == MemoryScope.GROUP) {
            return MemoryListKind.GROUP;
        }
        if (memory.retrieval() == MemoryRetrieval.ALWAYS) {
            return MemoryListKind.ALWAYS;
        }
        if (memory.entryType() == MemoryEntryType.DOCUMENT && !MemoryTopics.topicCollection(memory.collection())) {
            return MemoryListKind.DOCUMENT;
        }
        return MemoryListKind.TOPIC;
    }
}
