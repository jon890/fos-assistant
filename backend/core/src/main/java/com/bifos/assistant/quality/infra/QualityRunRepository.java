package com.bifos.assistant.quality.infra;

import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.domain.type.QualityRunStatus;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

/** 확인·평가 기록의 저장소다. */
public interface QualityRunRepository extends JpaRepository<QualityRun, Long> {

    Optional<QualityRun> findByPublicId(UUID publicId);


    /** 그 실행 슬롯을 쥔 줄이다. 유일 제약이 한 줄만 허용한다. 공통 시작 잠금 안에서 읽는다. */
    Optional<QualityRun> findByRunSlot(String runSlot);


    /** 그룹에서 지금 도는 그 종류의 확인이다. 시작 잠금 안에서 읽는다. */
    Optional<QualityRun> findFirstByGroupIdAndKindAndStatusOrderByIdDesc(
        Long groupId, QualityRunKind kind, QualityRunStatus status);


    /** 그 상태의 줄 수다. 배포가 진행 중인 확인과 평가를 셀 때 쓴다. */
    long countByStatus(QualityRunStatus status);


    /** 서버가 다시 떴을 때 끝내지 못한 그 종류의 줄이다. */
    List<QualityRun> findByKindAndStatus(QualityRunKind kind, QualityRunStatus status);


    /** 그룹의 그 종류 확인을 최근 순으로 읽는다. 첫 쪽이다. */
    List<QualityRun> findByGroupIdAndKindOrderByIdDesc(Long groupId, QualityRunKind kind, Pageable page);


    /** {@code id} 보다 앞선 확인을 최근 순으로 읽는다. 다음 쪽이다. */
    List<QualityRun> findByGroupIdAndKindAndIdLessThanOrderByIdDesc(Long groupId, QualityRunKind kind, Long id, Pageable page);


    /** 그룹에서 그 시각부터 시작한 그 종류의 줄을 오래된 것부터 읽는다. 기간을 모아 셀 때 쓴다. */
    List<QualityRun> findByGroupIdAndKindAndStartedAtGreaterThanEqualOrderByStartedAtAscIdAsc(Long groupId, QualityRunKind kind, Instant from);


    /** 그 시각 전에 시작해 그 상태로 끝난 그 종류의 줄이다. 보관 기간이 지난 대화를 찾는다. */
    List<QualityRun> findByKindAndStatusAndStartedAtBefore(QualityRunKind kind, QualityRunStatus status, Instant before);


    /** 그 상태가 아닌 그 종류의 줄이다. 비우기가 끝나지 않은 끝난 평가를 찾는다. */
    List<QualityRun> findByKindAndStatusNot(QualityRunKind kind, QualityRunStatus status);
}
