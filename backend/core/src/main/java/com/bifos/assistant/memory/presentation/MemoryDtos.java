package com.bifos.assistant.memory.presentation;

import com.bifos.assistant.memory.application.dto.KnowledgeProposal;
import com.bifos.assistant.memory.application.MemoryProvenanceLinks;
import com.bifos.assistant.memory.application.dto.MemorySource;
import com.bifos.assistant.memory.application.dto.UndoableMerge;
import com.bifos.assistant.memory.application.dto.ProvenanceLink;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.entity.Memory;
import com.bifos.assistant.memory.domain.entity.MemoryRevision;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.profilehold.application.MemoryExecutionReads;
import com.bifos.assistant.memory.profilehold.domain.MemoryProfileHold;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;

@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class MemoryDtos {
    public record CreateMemoryRequest(
        MemoryScope scope,
        @NotBlank @Size(max = 200) String title,
        @NotBlank String content,
        Boolean alwaysInject) {
    }

    public record UpdateMemoryRequest(
        @NotBlank String content, @NotNull Boolean alwaysInject) {
    }

    /**
     * 화면에 보내는 Memory 한 줄이다.
     *
     * <p>{@code omittedFromContext} 는 지금 조립하면 자리가 없어 실리지 않을 항목이라는 뜻이다.
     * 본문이 상한을 넘거나 앞선 항목들이 자리를 다 쓴 경우가 여기 해당한다. 목록을 조회할 때만
     * 판정하고, 한 항목만 돌려주는 응답은 언제나 거짓이다.
     *
     * <p>{@code sourceAgentName} 과 {@code sourceAgentDeleted} 는 에이전트가 남긴 기억의 출처다. 목록을 조회할 때만
     * 채우고 뜻은 {@link MemorySource} 가 갖는다. 에이전트가 남기지 않았거나 한 항목만 돌려주는 응답은 null 과 거짓이다.
     *
     * <p>{@code unreadable} 이 참이면 그 줄을 풀지 못했다. 제목은 「읽지 못함」, 본문은 빈 글이고 화면은 고치기를 막는다
     * (ADR-20261103 / memory-encryption).
     *
     * <p>{@code provenance} 는 어디서 알았는지의 표시다. 대화 링크는 목록을 조회할 때만 풀고, 한 항목만 돌려주는 응답은 표시만 낸다.
     *
     * <p>{@code kind}, {@code state}, {@code key}, {@code summary}, {@code collection}, {@code merge} 는 한 목록으로 그리는 칸이다. 뜻은
     * {@code docs/features/memory/memory-capture-rules/design.md} 의 「목록, 이력, 보관 API」 가 갖는다. {@code merge} 는 그 항목이 아직 되돌릴 수 있는
     * 합치기로 만든 새 문서일 때만 채우고, 목록을 조회할 때만 판정한다.
     *
     * <p>{@code profileMoving} 은 사용자 프로필로 옮기는 중인 기억의 표시다. 목록을 조회할 때만 채우고 가림이 없으면 null 이다. 본문은 가림과 상관없이
     * 원문이다(스펙 DECISION36).
     */
    public record MemoryView(
        Long id,
        String scope,
        Long ownerUserId,
        Long groupId,
        String title,
        String content,
        boolean alwaysInject,
        String status,
        Long proposedByExecutionId,
        Long acceptedByUserId,
        Instant acceptedAt,
        Instant createdAt,
        Instant updatedAt,
        boolean omittedFromContext,
        String sourceAgentName,
        boolean sourceAgentDeleted,
        boolean unreadable,
        String documentProposal,
        Long proposedDocumentTargetId,
        List<ProvenanceView> provenance,
        String kind,
        String state,
        String key,
        String summary,
        String collection,
        MergeView merge,
        ProfileMovingView profileMoving) {
        static MemoryView from(Memory memory) {
            return from(memory, false, null, null, MemoryProvenanceLinks.unlinked(memory), null, null);
        }


        static MemoryView from(
            Memory memory,
            boolean omittedFromContext,
            MemorySource source,
            KnowledgeProposal proposal,
            List<ProvenanceLink> provenance,
            UndoableMerge merge,
            MemoryProfileHold hold) {
            return new MemoryView(
                memory.id(),
                memory.scope().name(),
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
                ProvenanceView.of(provenance),
                kindOf(memory),
                memory.retrieval() == MemoryRetrieval.ARCHIVE ? "ARCHIVED" : "ACTIVE",
                memory.documentKey(),
                memory.readable() ? memory.summary() : "",
                memory.collection(),
                MergeView.of(merge),
                ProfileMovingView.of(memory, hold));
        }


        /** 그룹 기억, 항상 싣는 항목, 주제 문서가 아닌 사람의 문서, 나머지(개인 맥락 주제 문서와 남은 제안) 순으로 정한다. */
        private static String kindOf(Memory memory) {
            if (memory.scope() == MemoryScope.GROUP) {
                return "GROUP";
            }
            if (memory.retrieval() == MemoryRetrieval.ALWAYS) {
                return "ALWAYS";
            }
            if (memory.entryType() == MemoryEntryType.DOCUMENT && !MemoryCollection.KNOWLEDGE.key().equals(memory.collection())) {
                return "DOCUMENT";
            }
            return "TOPIC";
        }
    }

    /** 출처별 한꺼번에 지우기의 요청이다. 사람이 고르는 표시는 바깥 글과 사람이 묻지 않은 실행 둘이다. */
    public record ForgetByProvenanceRequest(@NotNull ForgetProvenanceKind kind) {
    }

    public enum ForgetProvenanceKind {
        EXTERNAL,
        UNATTENDED
    }

    /** 출처별 지우기를 되돌릴 번호다. 지운 응답의 번호를 그대로 준다. */
    public record UndoForgetByProvenanceRequest(@NotNull @Size(max = 10000) List<@NotNull Long> ids) {
    }

    /** 지우거나 되돌린 번호와 그 수다. */
    public record ForgetByProvenanceView(List<Long> ids, int count) {
        static ForgetByProvenanceView of(List<Long> ids) {
            return new ForgetByProvenanceView(ids, ids.size());
        }
    }

    /** 되돌리기 시간 안의 합치기다. 합치기 기록 번호, 되돌리면 돌아올 옛 문서 수(함께 옮긴 제안은 빼고), 되돌릴 수 있는 마지막 때. */
    public record MergeView(Long captureId, int count, Instant undoableUntil) {
        static MergeView of(UndoableMerge merge) {
            return merge == null ? null : new MergeView(merge.captureId(), merge.count(), merge.until());
        }
    }

    /**
     * 사용자 프로필로 옮기는 중인 기억의 표시다. 화면의 문구와 묶음은 {@code docs/features/memory/user-profile/design.md} 의 「기억 화면 표시(PR2 서버, PR3 화면)」 가 갖는다.
     *
     * <p>{@code fields} 는 가린 칸의 키다. 나누지 못했거나 가림을 풀지 못했으면 비어 있다. {@code whole} 은 실행용 읽기가 그 기억 전체를 빼는지다. 칸 내용뿐인
     * 기억, 나눈 뒤 바뀐 기억, 나누지 못한 기억, 가림을 풀지 못한 기억이 참이고 「늘 아는 것」 에서 빠진다.
     */
    public record ProfileMovingView(List<String> fields, boolean whole) {
        static ProfileMovingView of(Memory memory, MemoryProfileHold hold) {
            return hold == null ? null : new ProfileMovingView(List.copyOf(hold.heldFields()), MemoryExecutionReads.dropped(memory, hold));
        }
    }

    /** 버전 하나다. 지운 버전은 제목, 요약, 본문 없이 {@code erased} 와 지운 때만 낸다. {@code reason} 은 적힌 까닭이 없으면 바뀐 종류다. */
    public record RevisionView(
        int revision, Instant changedAt, String reason, String title, String summary, String content, boolean erased, Instant erasedAt) {
        static RevisionView from(MemoryRevision revision) {
            String reason = revision.reason() == null ? revision.changeType().name() : revision.reason();
            if (revision.erasedAt() != null) {
                return new RevisionView(revision.id().revision(), revision.changedAt(), reason, null, null, null, true, revision.erasedAt());
            }
            return new RevisionView(revision.id().revision(), revision.changedAt(), reason, revision.title(), revision.summary(),
                revision.content(), false, null);
        }
    }

    /**
     * 출처 표시 하나다. 뜻은 {@link ProvenanceLink} 가 갖는다. {@code conversationId} 는 대화 화면이 여는 대화의 공개 식별자다.
     */
    public record ProvenanceView(String kind, Instant at, UUID conversationId, Long executionId) {
        public static List<ProvenanceView> of(List<ProvenanceLink> links) {
            if (links == null) {
                return List.of();
            }
            return links.stream().map(link -> new ProvenanceView(link.kind().name(), link.at(), link.chatId(), link.executionId())).toList();
        }
    }

    /** 문서를 만든다. 꺼내는 방식은 받지 않는다. 늘 SEARCH 다(ADR-057). */
    public record CreateDocumentRequest(
        @NotBlank String collection,
        @NotBlank String documentKey,
        @NotBlank @Size(max = 200) String title,
        @NotBlank @Size(max = 12000) String content) {
    }

    /** 문서를 고친다. {@code expectedRevision} 은 화면이 읽은 판 번호다. */
    public record UpdateDocumentRequest(
        @NotBlank @Size(max = 12000) String content,
        @NotNull Integer expectedRevision) {
    }

    public record PlaceDocumentRequest(@NotNull Integer expectedRevision) {
    }

    /** 문서 목록의 한 줄이다. 본문을 넣지 않는다. 출처 표시의 대화 링크는 목록을 조회할 때만 푼다. */
    public record DocumentSummaryView(
        Long id,
        String collection,
        String documentKey,
        String title,
        int revision,
        Instant updatedAt,
        boolean archived,
        List<ProvenanceView> provenance) {
        static DocumentSummaryView from(Memory memory) {
            return from(memory, MemoryProvenanceLinks.unlinked(memory));
        }


        static DocumentSummaryView from(Memory memory, List<ProvenanceLink> provenance) {
            return new DocumentSummaryView(
                memory.id(),
                memory.collection(),
                memory.documentKey(),
                memory.title(),
                memory.revision(),
                memory.updatedAt(),
                memory.retrieval() == MemoryRetrieval.ARCHIVE,
                ProvenanceView.of(provenance));
        }
    }

    /** 문서 하나다. 본문은 평문이다. */
    public record DocumentView(
        Long id,
        String collection,
        String documentKey,
        String title,
        int revision,
        Instant updatedAt,
        boolean archived,
        String content) {
        static DocumentView from(Memory memory, String content) {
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
    }

    public record CollectionView(String key, String displayName) {
        static CollectionView from(MemoryCollection collection) {
            return new CollectionView(collection.key(), collection.displayName());
        }
    }

}
