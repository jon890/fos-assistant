package com.bifos.assistant.usage.execution.domain;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.NoArgsConstructor;
import lombok.experimental.Accessors;
import org.hibernate.annotations.ColumnDefault;
import org.hibernate.annotations.Immutable;

/**
 * 실행 줄({@code agent_execution})의 로그인 판단 실행 표시만 보는 읽기 전용 모양이다. 쓰기는 저장소의 update 로만 한다. 실행 엔티티에 칸을 두지 않아
 * 엔티티 저장이 이 값을 덮지 않는다. 뜻은 {@code backend/docs/data-schema.md} 의 「agent_execution」 이 갖는다. 새 테이블이 아니다.
 */
@Entity
@Immutable
@Table(name = "agent_execution")
@Getter
@NoArgsConstructor(access = AccessLevel.PROTECTED)
@Accessors(fluent = true)
public class LoginJudgeMark {

    @Id
    private Long id;

    /** 로그인 화면 판단 실행인가. Hermes 에 보내기 전에 참으로 적는다. */
    @ColumnDefault("false")
    @Column(name = "login_judge", nullable = false, insertable = false, updatable = false)
    private boolean loginJudge;

    /** 판단 실행의 Hermes session 과 기록 파일을 지운 때. 아직이면 null 이다. */
    @Column(name = "judge_purged_at", insertable = false, updatable = false)
    private Instant judgePurgedAt;
}
