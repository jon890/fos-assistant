package com.bifos.assistant.memory.domain.entity;

import com.bifos.assistant.shared.domain.CreatedAtEntity;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.ReplacedMemoryIdsConverter;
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
import java.time.Instant;
import java.util.List;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 에이전트가 {@code memory_remember} 로 남긴 기록 한 줄이다(ADR-20261204 / memory-direct-save).
 *
 * <p>대화의 답 아래에 「기억했어요」 와 제안 카드를 그리고, 되돌리기가 무엇을 되돌릴지 정한다. 칸의 뜻은
 * {@code backend/docs/data-schema.md} 의 「memory_capture」 가 갖는다.
 */
@Entity
@Table(name = "memory_capture")
@Getter
@Accessors(fluent = true)
@NoArgsConstructor(access = AccessLevel.PROTECTED)
public class MemoryCapture extends CreatedAtEntity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "memory_id", nullable = false)
    private Long memoryId;

    @Column(name = "user_id", nullable = false)
    private Long userId;

    /** 기록을 남긴 실행의 대화다. 대화 밖의 실행이면 null 이다. */
    @Column(name = "conversation_id")
    private Long conversationId;

    @Column(name = "execution_id", nullable = false)
    private Long executionId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MemoryCaptureKind kind;

    /**
     * 되돌릴 때 견주는 판 번호다. {@code CREATED} 는 저장한 때의 판, {@code UPDATED} 는 고치기 전의 판이다. {@code PROPOSED}
     * 는 null 이다.
     */
    @Column(name = "base_revision")
    private Integer baseRevision;

    /** 기존 제안을 받아들인 기록이면 승인 전 상태다. 새 항목과 본문 수정은 null 이다. */
    @Enumerated(EnumType.STRING)
    @Column(name = "previous_status", length = 20)
    private MemoryStatus previousStatus;

    /** 기록을 남긴 대화가 그 전에 바깥 글을 읽는 도구를 불렀는가. 승인 카드가 「바깥 글을 읽은 대화에서 나온 제안」 이라고 보인다. */
    @Column(name = "external_read", nullable = false)
    private boolean externalRead;

    @Column(name = "undone_at")
    private Instant undoneAt;

    /**
     * 합치기에서 새 기억이 대신한 옛 기억 번호다. 바로 저장은 실제로 대신한 번호, 제안은 받아들일 때 대신할 번호이고, 받아들이면 실제로 대신한 번호로 고친다.
     * 합치기가 아니면 빈 목록이다.
     */
    @Convert(converter = ReplacedMemoryIdsConverter.class)
    @Column(name = "replaced_memory_ids", length = 512)
    @Getter(AccessLevel.NONE)
    private List<Long> replacedMemoryIds = List.of();


    public static MemoryCapture of(
        Long memoryId,
        Long userId,
        Long conversationId,
        Long executionId,
        MemoryCaptureKind kind,
        Integer baseRevision,
        MemoryStatus previousStatus,
        boolean externalRead) {
        MemoryCapture capture = new MemoryCapture();
        capture.memoryId = memoryId;
        capture.userId = userId;
        capture.conversationId = conversationId;
        capture.executionId = executionId;
        capture.kind = kind;
        capture.baseRevision = baseRevision;
        capture.previousStatus = previousStatus;
        capture.externalRead = externalRead;
        return capture;
    }


    /** 대신한(제안이면 대신할) 옛 기억 번호다. 칸이 비었으면 빈 목록이다. */
    public List<Long> replacedMemoryIds() {
        return replacedMemoryIds == null ? List.of() : replacedMemoryIds;
    }


    /** 대신한(제안이면 대신할) 옛 기억 번호를 적는다. */
    public MemoryCapture replacing(List<Long> ids) {
        replacedMemoryIds = List.copyOf(ids);
        return this;
    }


    /** 사람이 되돌렸다. 대화에 다시 그리지 않는다. */
    public void undo(Instant at) {
        undoneAt = at;
    }


    public boolean undone() {
        return undoneAt != null;
    }
}
