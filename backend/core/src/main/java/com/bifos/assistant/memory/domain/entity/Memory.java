package com.bifos.assistant.memory.domain.entity;

import com.bifos.assistant.shared.domain.CreatedAtEntity;
import com.bifos.assistant.memory.domain.MemoryCollection;
import com.bifos.assistant.memory.domain.MemoryKinds;
import com.bifos.assistant.memory.domain.MemoryKindsConverter;
import com.bifos.assistant.memory.domain.MemoryTopics;
import com.bifos.assistant.memory.domain.MemoryPlacement;
import com.bifos.assistant.memory.domain.MemoryProvenance;
import com.bifos.assistant.memory.domain.MemoryProvenanceConverter;
import com.bifos.assistant.memory.domain.MemoryText;
import com.bifos.assistant.memory.domain.MemoryTextOpener;
import com.bifos.assistant.memory.domain.SealedMemoryText;
import com.bifos.assistant.memory.domain.StoredMemoryText;
import com.bifos.assistant.memory.domain.TaskProposal;
import com.bifos.assistant.memory.domain.type.MemoryEntryType;
import com.bifos.assistant.memory.domain.type.MemoryRetrieval;
import com.bifos.assistant.memory.domain.type.MemoryScope;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import jakarta.persistence.Column;
import jakarta.persistence.Convert;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 사용자와 그룹에 대해 에이전트가 알아야 할 것 하나다. {@code SERVICE} 범위에는 공용 작업 지식과 비서 지시문도 둔다. 흐름은
 * {@code docs/features/memory/memory/flow.md} 가 갖는다.
 *
 * <p>{@code USER} 는 {@code ownerUserId} 가, {@code GROUP} 은 {@code groupId} 가 주인이고 {@code SERVICE} 는 주인 칸이 비어 있다. {@code ACCEPTED}
 * 만 실행에 넣는다. {@code PROPOSED} 는 사람이 아직 보지 않아 사실로 쓰지 않는다.
 *
 * <p>{@code archivable} 칸은 옛 자동 보관 허락 표시라 매핑하지 않는다. 뒤 PR 이 지운다.
 *
 * <p>저장 필드는 주인 key 의 암호문이고, {@code dataKeyId} 가 비면 암호화가 꺼진 설치의 평문이다. 읽는 곳은 title, content, summary 메서드를 쓴다.
 */
@Entity
@Table(name = "memory")
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class Memory extends CreatedAtEntity implements Cloneable {

    /** 요약 줄의 최대 글자 수다. 운영 설정이 아니라 코드에 둔다(스펙 DECISION15). */
    public static final int SUMMARY_MAX = 200;

    /** 따로 정하지 않은 항목이 가는 collection 이다. 기존 Memory 가 모두 여기 있다. */
    public static final String DEFAULT_COLLECTION = "core";

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MemoryScope scope;

    @Column(name = "owner_user_id")
    private Long ownerUserId;

    @Column(name = "group_id")
    private Long groupId;

    @Column(nullable = false, length = 64)
    private String collection;

    @Enumerated(EnumType.STRING)
    @Column(name = "entry_type", nullable = false, length = 20)
    private MemoryEntryType entryType;

    /**
     * 문서의 이름이다. 같은 주인의 한 collection 안에서 유일하다. 개인 기억은 {@code memory-<번호>} 를 받고 겹치면 무작위 꼬리를 붙인다. 개인 작업 지식은
     * {@code <사이트 key>--<절 key>} 나 {@code topic-…}, 비서 지시문은 {@code instruction/<열쇠>@<모양 번호>} 다. {@code instruction/_edition} 은
     * 지금 쓰는 지시문의 목록이고 그 {@code revision} 이 판 번호다.
     */
    @Column(name = "document_key", length = 128)
    private String documentKey;

    /**
     * {@code SERVICE} 줄의 {@link #documentKey} 이고 다른 범위면 null 이다. DB 가 만드는 칸이라 새로 넣은 객체에는 비어 있다.
     *
     * <p>서비스 문서를 유일 색인으로 찾는 조회 조건에만 쓴다. {@code document_key} 만으로 찾으면 색인이 없어 잠그는 조회가 표 전체를 잠근다.
     */
    @Column(name = "service_document_key", length = 128, insertable = false, updatable = false,
        columnDefinition = "varchar(128) generated always as (case when scope = 'SERVICE' then document_key else null end)")
    private String serviceDocumentKey;

    /** 풀지 못한 줄의 제목 자리에 내는 글이다. */
    public static final String UNREADABLE_TITLE = "읽지 못함";

    /** 저장된 제목이다. {@link #dataKeyId} 가 있으면 암호문이다. 길이는 암호문에 맞춘 것이고 입력 제한 200자는 요청 검사가 지킨다. */
    @Column(name = "title", nullable = false, length = 1200)
    private String storedTitle;

    /** 저장된 본문이다. {@link #dataKeyId} 가 있으면 암호문이다. */
    @Column(name = "content", nullable = false, columnDefinition = "LONGTEXT")
    private String storedContent;

    /** 저장된 요약이다. {@link #dataKeyId} 가 있으면 암호문이다. {@code NULL} 은 정한 적 없음, 빈 글은 요약 없음이다. */
    @Column(name = "summary", columnDefinition = "TEXT")
    private String storedSummary;

    /** 제목과 본문, 요약을 암호화한 데이터 key({@code user_data_key.id}). 비어 있으면 평문이고, 개인과 그룹의 평문 줄은 다음에 고칠 때 암호화한다. */
    @Column(name = "data_key_id")
    private Long dataKeyId;

    @Transient
    @Getter(AccessLevel.NONE)
    private MemoryText plain;

    @Transient
    @Getter(AccessLevel.NONE)
    private boolean unreadable;

    @Transient
    @Getter(AccessLevel.NONE)
    private MemoryTextOpener opener;

    /** 실행에 보낼 가린 글의 복사본({@link #maskedView})인가. 의미 점수를 매기지 않는다. 저장된 임베딩은 원문으로 만든 것이다. */
    @Transient
    private boolean heldView;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MemoryRetrieval retrieval;

    /** {@link #retrieval} 로 옮긴 옛 칸이다. {@code ALWAYS} 일 때만 참으로 적고 읽지 않는다. */
    @Column(name = "always_inject", nullable = false)
    private boolean alwaysInject;

    /** 지금 값의 판 번호다. 1 에서 시작하고 고칠 때마다 1 씩 는다. */
    @Column(nullable = false)
    private int revision;

    /** 사람이 직접 적었으면 비어 있다. {@code brain} 은 예전에 개인 지식에서 들인 줄이고 지금은 들이는 길이 없다. */
    @Column(name = "source_type", length = 32)
    private String sourceType;

    @Column(name = "source_ref", length = 512)
    private String sourceRef;

    @Column(name = "source_date")
    private LocalDate sourceDate;

    /** 작업 지식을 마지막으로 써서 일을 끝낸 날이다. {@link #failureCount} 와 함께, 실행이 읽은 버전이 그대로일 때만 전용 쿼리가 바꾼다. */
    @Column(name = "last_used_on", insertable = false, updatable = false)
    private LocalDate lastUsedOn;

    /** 작업 지식을 쓰고 이어서 실패한 횟수다. 성공하면 0 이 된다. */
    @ColumnDefault("0")
    @Column(name = "failure_count", nullable = false, insertable = false, updatable = false)
    private int failureCount;

    /** 작업 지식의 정리 후보를 그대로 두기로 확인한 날이다. */
    @Column(name = "task_cleanup_reviewed_on", insertable = false, updatable = false)
    private LocalDate taskCleanupReviewedOn;

    /** 배포가 한 번 계산한, 브라우저 공통 요령과 같은 채 남은 공용 사이트 파일의 줄이다. 엔티티는 읽기만 하고 마이그레이션이 채우며 전용 쿼리가 비운다. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "task_common_overlap", columnDefinition = "JSON", insertable = false, updatable = false)
    private List<String> taskCommonOverlap;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MemoryStatus status;

    @Column(name = "proposed_by_execution_id")
    private Long proposedByExecutionId;

    /** 공용 작업 지식의 같은 제안이 두 줄이 되지 않게 하는 값이다. 개인 기억과 문서는 쓰지 않고, 예전에 남은 값은 고칠 때 비운다. */
    @Column(name = "proposal_dedup_key", unique = true, length = 64)
    private String proposalDedupKey;

    /** 공용 작업 지식의 제안에만 있다. 제안 줄은 문서 key, 제안한 사용자와 실행을 비우고 버전 기록을 남기지 않는다. 닫을 때 원문을 비운다. */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "task_proposal", columnDefinition = "JSON")
    private TaskProposal taskProposal;

    @Column(name = "accepted_by_user_id")
    private Long acceptedByUserId;

    @Column(name = "accepted_at")
    private Instant acceptedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    /**
     * 이 항목을 대신한 새 항목의 번호다(ADR-20261202 / table-drop-steps). 차 있으면 조립, 검색, 읽기, 임베딩에서 빠지고 사람이 보는 목록에는 남는다. 더 새로 채우지 않고
     * 전용 쿼리가 비우기만 한다. 남은 옛 줄은 하루 정리가 지운다. 외래 키는 없다.
     */
    @Column(name = "superseded_by_memory_id", insertable = false, updatable = false)
    private Long supersededByMemoryId;

    /** 프로필로 옮기는 중인 칸 조각의 가림 글이다. {@link #dataKeyId} 가 있으면 암호문이고, 비면 가림이 없다. 가림의 버전이 지금 버전과 다르면 낡은 가림이다. */
    @Getter(AccessLevel.NONE)
    @Column(name = "profile_hold", columnDefinition = "TEXT", insertable = false, updatable = false)
    private String profileHold;

    /** 어디서 알았는지의 표시다. 실행에 넣지 않는다. 더하고 비우는 규칙은 부르는 쪽이 {@link MemoryProvenance} 로 정한다. */
    @Convert(converter = MemoryProvenanceConverter.class)
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "provenance", columnDefinition = "JSON")
    private MemoryProvenance provenance = MemoryProvenance.NONE;

    /**
     * 커리어 문서의 종류다. 넣을 때 함께 적고 그 뒤에는 저장소의 전용 쿼리만 바꾼다. 먼저 읽어 둔 엔티티가 뒤에 저장되며 옛 종류로 덮지 않게 한다(rule-68).
     */
    @Convert(converter = MemoryKindsConverter.class)
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "kinds", columnDefinition = "JSON", updatable = false)
    private MemoryKinds kinds = MemoryKinds.NONE;


    private Memory(
        MemoryScope scope,
        Long ownerUserId,
        Long groupId,
        String title,
        String content,
        MemoryPlacement placement,
        MemoryStatus status,
        Long proposedByExecutionId,
        Instant now) {
        this.scope = scope;
        this.ownerUserId = ownerUserId;
        this.groupId = groupId;
        this.storedTitle = title;
        this.storedContent = content;
        this.storedSummary = "";
        this.plain = new MemoryText(title, content, "");
        this.collection = placement.collection();
        this.entryType = MemoryEntryType.MEMORY;
        place(placement.retrieval());
        this.revision = 1;
        this.status = status;
        this.proposedByExecutionId = proposedByExecutionId;
        this.updatedAt = now;
    }


    public static Memory accepted(
        MemoryScope scope,
        Long ownerUserId,
        Long groupId,
        String title,
        String content,
        MemoryPlacement placement,
        Long acceptedByUserId,
        Instant now) {
        Memory memory = new Memory(scope, ownerUserId, groupId, title, content, placement, MemoryStatus.ACCEPTED, null, now);
        memory.acceptedByUserId = acceptedByUserId;
        memory.acceptedAt = now;
        return memory;
    }


    /** 사용자가 직접 쓴 문서다. 곧 ACCEPTED 이고 꺼내는 방식은 SEARCH 로 고정한다(ADR-057). */
    public static Memory document(Long ownerUserId, String collection, String documentKey, String title, String content, Instant now) {
        return accepted(MemoryScope.USER, ownerUserId, null, title, content,
            new MemoryPlacement(collection, MemoryRetrieval.SEARCH), ownerUserId, now).asDocument(documentKey);
    }


    /** core collection 의 색인 항목으로 둔 {@link #proposed} 다. */
    public static Memory proposedUser(Long ownerUserId, String title, String content, Long proposedByExecutionId, Instant now) {
        return proposed(ownerUserId, title, content, MemoryPlacement.core(MemoryRetrieval.SEARCH), proposedByExecutionId, now);
    }


    /** 에이전트가 {@code memory_remember} 로 제안한 개인 항목이다(ADR-20261204 / memory-auto-save). */
    public static Memory proposed(
        Long ownerUserId, String title, String content, MemoryPlacement placement, Long proposedByExecutionId, Instant now) {
        return new Memory(MemoryScope.USER, ownerUserId, null, title, content, placement, MemoryStatus.PROPOSED, proposedByExecutionId, now);
    }


    public static Memory proposedForService(TaskProposal proposal, String content, String fingerprint, Instant now) {
        Memory memory = new Memory(MemoryScope.SERVICE, null, null, proposal.section(), content,
            new MemoryPlacement(MemoryCollection.TASK_KNOWLEDGE, MemoryRetrieval.SEARCH), MemoryStatus.PROPOSED, null, now).asDocument(null);
        memory.proposalDedupKey = fingerprint;
        memory.taskProposal = proposal;
        return memory;
    }


    public void updateTaskProposal(TaskProposal proposal, MemoryStatus next, String content, Instant now) {
        taskProposal = proposal;
        if (status != next) {
            status = next;
            revise(title(), content, "", null, retrieval, proposalDedupKey, now);
        }
    }


    /** 에이전트가 바로 저장한 개인 항목이다. 주인을 승인자로 적는다(ADR-20261204 / memory-auto-save). */
    public static Memory remembered(
        Long ownerUserId,
        String title,
        String content,
        MemoryPlacement placement,
        Long proposedByExecutionId,
        Instant now) {
        Memory memory = accepted(MemoryScope.USER, ownerUserId, null, title, content, placement, ownerUserId, now);
        memory.proposedByExecutionId = proposedByExecutionId;
        return memory;
    }


    /** 넣기 전의 새 개인 항목을 지식 문서로 바꾼다. 모델이 쓰는 지식 문서가 쓴다(ADR-20261203 / personal-knowledge). key 는 대체 제안이면 null 이다. */
    public Memory asDocument(String key) {
        this.entryType = MemoryEntryType.DOCUMENT;
        this.documentKey = key;
        return this;
    }


    /** 넣기 전의 새 문서가 같은 key 로 지운 문서의 버전을 이어 가게 한다. 지우기 전에 읽은 버전이 새 문서와 맞지 않게 하려는 것이다. */
    public Memory continuingFrom(int lastRevision) {
        this.revision = lastRevision + 1;
        return this;
    }


    /** 넣은 기억 항목에 주제 key 를 준다. 이름은 {@code MemoryTopicKeys} 가 정한다. 합치기는 key 를 넘기기 전에 null 로 비운다. */
    public void assignTopicKey(String key) {
        this.documentKey = key;
    }


    /** 요약은 개인 범위의 주제 문서(사실과 작업 지식 밖의 문서)만 가진다. 그룹 기억, 작업 지식, 출처 원문은 빈 글만 받는다. null 은 빈 글이다. */
    private String requireSummary(String summary) {
        String value = summary == null ? "" : summary;
        boolean summarized = MemoryTopics.topicEntry(entryType, collection);
        if (!value.isEmpty() && (scope != MemoryScope.USER || !summarized)) {
            throw new IllegalArgumentException("only a user memory has a summary");
        }
        return value;
    }


    /** 사람이 받아들인다. 이때부터 주입 대상이 된다. */
    public void accept(Long userId, Instant at) {
        status = MemoryStatus.ACCEPTED;
        acceptedByUserId = userId;
        acceptedAt = at;
        updatedAt = at;
    }


    /** 사람이 물린다. 주입되지 않는다. */
    public void reject(Instant at) {
        status = MemoryStatus.REJECTED;
        updatedAt = at;
    }


    /** 대화의 기억 지우기가 지우기 대기로 바꾸거나 되돌린다. 버전을 올려 앞선 되돌리기와 열어 둔 화면의 쓰기가 버전 검사에 걸린다. */
    public void changeStatus(MemoryStatus next, Instant at) {
        status = next;
        revision += 1;
        updatedAt = at;
    }


    /** 기존 제안을 받아들인 기록을 되돌린다. 승인 정보도 지워 다시 주입되지 않게 한다. */
    public void restoreProposal(Instant at) {
        status = MemoryStatus.PROPOSED;
        acceptedByUserId = null;
        acceptedAt = null;
        updatedAt = at;
    }


    /**
     * 제목과 본문, 요약, 꺼내는 방식을 고치고 revision 을 하나 올린다. 풀지 못한 줄은 부르는 쪽이 먼저 거절하고, 고치기 전의 값은 부르는 쪽이
     * {@link MemoryRevision#of} 로 먼저 남긴다. 제목은 대화의 기억 지우기만 바꾸고 나머지는 지금 제목을 그대로 준다.
     *
     * @param summary 새 요약. 빈 글이면 요약이 없다
     * @param sealed 주인 데이터 key 로 암호화한 새 제목과 본문, 요약. 암호화가 꺼진 설치면 null 이다
     */
    public void revise(
        String title,
        String content,
        String summary,
        SealedMemoryText sealed,
        MemoryRetrieval retrieval,
        String updatedProposalDedupKey,
        Instant at) {
        String newSummary = requireSummary(summary);
        // 암호문을 받았으면 저장 필드에 바로 적어 평문이 저장 필드에 놓이는 순간이 없다. 암호화가 꺼진 설치만 평문을 적는다
        this.storedTitle = sealed == null ? title : sealed.title();
        this.storedContent = sealed == null ? content : sealed.content();
        this.storedSummary = sealed == null ? newSummary : sealed.summary();
        this.dataKeyId = sealed == null ? null : sealed.dataKeyId();
        this.plain = new MemoryText(title, content, newSummary);
        this.unreadable = false;
        place(retrieval);
        if (proposalDedupKey != null) {
            proposalDedupKey = updatedProposalDedupKey;
        }
        this.revision += 1;
        this.updatedAt = at;
    }


    /** 출처 표시를 바꾸고 이 항목을 낸다. 더하고 비우는 규칙은 부르는 쪽이 {@link MemoryProvenance} 로 정한다. */
    public Memory provenance(MemoryProvenance value) {
        this.provenance = value;
        return this;
    }


    /** 제목이다. 암호문이면 처음 부를 때 푼다. 풀지 못하면 {@link #UNREADABLE_TITLE} 이다. */
    public String title() {
        return opened().map(MemoryText::title).orElse(UNREADABLE_TITLE);
    }


    /** 본문이다. 암호문이면 처음 부를 때 푼다. 풀지 못하면 빈 글이다. */
    public String content() {
        return opened().map(MemoryText::content).orElse("");
    }


    /** 요약 줄이다. 없거나 풀지 못하면 빈 글이다. */
    public String summary() {
        return opened().map(MemoryText::summary).orElse("");
    }


    /** 제목과 본문을 풀었는가. 거짓이면 실행에 싣지 않고 고치지 않는다. */
    public boolean readable() {
        return opened().isPresent();
    }


    /** 저장된 글이 데이터 key 의 암호문인가. */
    public boolean sealed() {
        return dataKeyId != null;
    }


    /** 저장된 글과 key, 주인이다. 암호화와 풀기가 같은 AAD 를 만든다. */
    public StoredMemoryText stored() {
        return new StoredMemoryText(id, scope, scope == MemoryScope.USER ? ownerUserId : groupId,
            storedTitle, storedContent, storedSummary, dataKeyId);
    }


    /** 실행에 보낼 가린 글의 복사본이다. 영속성 문맥에 붙지 않고, 저장 칸은 원문 그대로라 복사본이 저장돼도 원문을 덮지 않는다(user-profile 설계 「가린 글로 읽기」). */
    public Memory maskedView(String title, String content, String summary) {
        try {
            Memory view = (Memory)super.clone();
            view.plain = new MemoryText(title, content, summary == null ? "" : summary);
            view.heldView = true;
            return view;
        } catch (CloneNotSupportedException e) {
            throw new IllegalStateException(e);
        }
    }


    /** 넣기 전의 종류를 정하거나, 저장소의 전용 쿼리로 바꾼 종류를 이미 읽은 줄에 맞춘다. 이 값만 바꿔서는 저장되지 않는다. */
    public Memory kinds(MemoryKinds value) {
        this.kinds = value;
        return this;
    }


    /** 읽어 올 때 복호화 도구를 붙인다. */
    public void attachOpener(MemoryTextOpener opener) {
        this.opener = opener;
    }


    /** 처음 넣기 전에 저장 필드를 빈 글로 바꾼다. 푼 글은 그대로 둔다. 줄 번호가 생긴 뒤 같은 트랜잭션에서 {@link #seal} 로 암호문을 적어 데이터베이스에 평문이 쓰이지 않게 한다(ADR-20261103 / memory-encryption). */
    public void detachForSealing() {
        opened();
        this.storedTitle = "";
        this.storedContent = "";
        this.storedSummary = "";
    }


    /** 주인 데이터 key 의 암호문을 적는다. 판 번호와 갱신 시각은 건드리지 않는다. */
    public void seal(SealedMemoryText sealed) {
        opened();
        this.storedTitle = sealed.title();
        this.storedContent = sealed.content();
        this.storedSummary = sealed.summary();
        this.dataKeyId = sealed.dataKeyId();
    }


    /** 넣기 전의 새 항목에 요약을 평문으로 적는다. {@code MemoryTexts.insert} 가 넣을 때 암호문으로 바꾼다. */
    public Memory fillSummary(String summary) {
        MemoryText opened = opened().orElseThrow(() -> new IllegalStateException("an unreadable memory is not filled"));
        String value = requireSummary(summary);
        this.storedSummary = value;
        this.plain = new MemoryText(opened.title(), opened.content(), value);
        return this;
    }


    private Optional<MemoryText> opened() {
        if (plain == null && !unreadable) {
            Optional<MemoryText> read = sealed()
                ? (opener == null ? Optional.empty() : opener.open(stored()))
                : Optional.of(new MemoryText(storedTitle, storedContent, storedSummary == null ? "" : storedSummary));
            plain = read.orElse(null);
            unreadable = read.isEmpty();
        }
        return Optional.ofNullable(plain);
    }


    /** USER 는 주인만, GROUP 은 같은 그룹의 사용자가 본다. 그룹이 없는 사용자는 GROUP 항목을 보지 못한다. */
    public boolean isReadableBy(Long userId, Long groupId) {
        return scope == MemoryScope.USER
            ? userId != null && Objects.equals(ownerUserId, userId)
            : scope == MemoryScope.GROUP && groupId != null && Objects.equals(this.groupId, groupId);
    }


    /** 꺼내는 방식을 적고 옛 칸을 같은 뜻으로 맞춘다. */
    private void place(MemoryRetrieval retrieval) {
        this.retrieval = retrieval;
        this.alwaysInject = retrieval == MemoryRetrieval.ALWAYS;
    }
}
