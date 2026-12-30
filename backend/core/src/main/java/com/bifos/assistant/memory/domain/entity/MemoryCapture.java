package com.bifos.assistant.memory.domain.entity;

import com.bifos.assistant.shared.domain.CreatedAtEntity;
import com.bifos.assistant.memory.domain.type.MemoryCaptureKind;
import com.bifos.assistant.memory.domain.type.MemoryStatus;
import jakarta.persistence.Column;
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
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/**
 * 에이전트가 {@code memory_remember}, 지식 문서 도구, {@code memory_forget} 으로 남긴 기록 한 줄이다(ADR-20261204 / memory-auto-save).
 *
 * <p>대화의 답 아래에 「기억했어요」, 「지웠어요」 를 그리고, 되돌리기가 무엇을 되돌릴지 정한다. 가리키는 기억이 지워질 수 있어 기억 번호에 외래 키를 걸지 않는다.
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

    /** 한 실행이 남길 수 있는 기록의 상한을 이 칸으로 센다. 지우기 기록은 세지 않는다. */
    @Column(name = "execution_id", nullable = false)
    private Long executionId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private MemoryCaptureKind kind;

    /**
     * 되돌릴 때 견주는 판 번호다. {@code CREATED} 는 저장한 때의 판, {@code UPDATED} 는 고치기 전의 판, {@code FORGOTTEN} 과 {@code FORGOTTEN_PART} 는
     * 지우기 직전의 판이다. 그 뒤에 사람이 다시 고쳤으면 판이 어긋나 되돌리지 않는다. 이제 새로 만들지 않는 옛 {@code PROPOSED}
     * 줄은 null 이고, 고치기 제안이던 줄만 고칠 항목의 판이다.
     */
    @Column(name = "base_revision")
    private Integer baseRevision;

    /**
     * 제안을 받아들였거나 하루 정리가 제안을 옮긴 기록이면 {@code PROPOSED} 이고, 그 밖에는 null 이다. 옛 기억까지 합친 {@code CREATED} 는 제안을 옮겼어도 null 이다.
     * {@code PROPOSED} 인 {@code CREATED} 를 되돌리면 항목을 지우지 않고 제안으로 돌린다. {@code UPDATED} 는 이 값과 상관없이 이전 판으로 돌린다.
     */
    @Enumerated(EnumType.STRING)
    @Column(name = "previous_status", length = 20)
    private MemoryStatus previousStatus;

    /** 기록을 남긴 대화가 그 전에 바깥 글을 읽는 도구를 불렀는가. 이 칸이 생기기 전의 줄은 거짓이다. */
    @Column(name = "external_read", nullable = false)
    private boolean externalRead;

    @Column(name = "undone_at")
    private Instant undoneAt;

    /**
     * 합치기에서 새 기억이 대신한 옛 기억 번호다. 바로 저장은 실제로 대신한 번호, 제안은 받아들일 때 대신할 번호이고, 받아들이면 실제로 대신한 번호로 고친다.
     * 합치기가 아니면 null 이고 빈 목록은 저장하지 않는다.
     */
    @JdbcTypeCode(SqlTypes.JSON)
    @Column(name = "replaced_memory_ids", columnDefinition = "VARCHAR(512)")
    @Getter(AccessLevel.NONE)
    private List<Long> replacedMemoryIds;

    /** 비서가 쓴 "바뀐 점 한 줄" 의 저장된 값이다. 기억이 암호문이면 암호문이다. 설명 없이 고쳤거나 고친 기록이 아니면 null 이다. */
    @Column(name = "change_note", length = 1024)
    private String storedChangeNote;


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
        replacedMemoryIds = ids.isEmpty() ? null : List.copyOf(ids);
        return this;
    }


    /** 저장할 모양으로 만든 "바뀐 점 한 줄" 을 적는다. */
    public MemoryCapture noting(String stored) {
        storedChangeNote = stored;
        return this;
    }


    /** 내용이 그대로인 채 항목의 버전만 올랐을 때 기준 버전을 옮긴다. 뒤 합치기를 되돌려 돌아온 문서의 앞 합치기가 쓴다. */
    public void baseRevision(int revision) {
        baseRevision = revision;
    }


    /** 사람이 되돌렸다. 대화에 다시 그리지 않는다. */
    public void undo(Instant at) {
        undoneAt = at;
    }


    public boolean undone() {
        return undoneAt != null;
    }
}
