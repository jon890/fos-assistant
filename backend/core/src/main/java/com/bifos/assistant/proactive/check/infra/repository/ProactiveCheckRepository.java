package com.bifos.assistant.proactive.check.infra.repository;

import java.util.Collection;
import com.bifos.assistant.proactive.check.domain.type.CheckOutcome;
import com.bifos.assistant.proactive.check.domain.ProactiveCheck;
import com.bifos.assistant.proactive.check.domain.ResumeItems;
import com.bifos.assistant.proactive.check.domain.type.CheckStatus;
import com.bifos.assistant.proactive.check.domain.type.CheckTrigger;
import jakarta.persistence.LockModeType;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProactiveCheckRepository extends JpaRepository<ProactiveCheck, Long> {

    /** 그 사용자의 그 에이전트의 마지막 살펴보기. 계기를 가리지 않는다. */
    Optional<ProactiveCheck> findFirstByUserIdAndAgentIdOrderByIdDesc(Long userId, Long agentId);


    /** 그 사용자의 그 에이전트의 그 계기들이 아닌 마지막 살펴보기. 상태 조회와 일정 응답이 기억 작업 계기를 빼고 읽는다. */
    Optional<ProactiveCheck> findFirstByUserIdAndAgentIdAndTriggerNotInOrderByIdDesc(
        Long userId, Long agentId, Collection<CheckTrigger> triggers);


    /** 그 사용자와 에이전트의 그 계기 살펴보기 가운데 열지 않은 보고가 있는가. 매일 깨우기의 건너뛰기가 읽는다. */
    boolean existsByUserIdAndAgentIdAndReportTextIsNotNullAndReportOpenedAtIsNullAndTriggerIn(
        Long userId, Long agentId, Collection<CheckTrigger> triggers);


    /** 그 사용자와 에이전트의 그 상태이고 그 계기가 아닌 살펴보기가 있는가. 겹친 시작을 막는다. */
    boolean existsByUserIdAndAgentIdAndStatusAndTriggerNot(Long userId, Long agentId, CheckStatus status, CheckTrigger trigger);


    /** 그 사용자와 에이전트의 그 상태이고 그 계기들이 아닌 살펴보기가 있는가. 겹친 시작을 막을 때 아침 브리핑과 비서 제안을 세지 않는다. */
    boolean existsByUserIdAndAgentIdAndStatusAndTriggerNotIn(Long userId, Long agentId, CheckStatus status, Collection<CheckTrigger> triggers);


    /** 그 루트 실행의 살펴보기가 그 계기인가. 도구 판정이 사건 실행 트리를 가린다(ADR-20261105 / event-watch). */
    boolean existsByRootExecutionIdAndTrigger(Long rootExecutionId, CheckTrigger trigger);


    /** 그 사용자의 그 계기 살펴보기 가운데 그 시각부터 시작한 것이다. 하루 정리의 하루 상한과 그날 진행을 센다. */
    List<ProactiveCheck> findByUserIdAndTriggerAndStartedAtGreaterThanEqualOrderByIdAsc(Long userId, CheckTrigger trigger, Instant since);


    /**
     * 그 사용자의 그 계기 살펴보기 가운데 돌고 있지 않은 것을 지운다. 평가 전용 사용자의 비서 제안을 다시 열기 전에만 쓴다. 지운 행 수를 돌려준다.
     *
     * <p>외래 키로 이 살펴보기를 가리키는 표는 없다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ProactiveCheck c where c.userId = :userId and c.trigger = :trigger and c.status <> :running")
    int deleteEndedOfUser(@Param("userId") Long userId, @Param("trigger") CheckTrigger trigger, @Param("running") CheckStatus running);


    /** 그 계기와 상태의 살펴보기다. 하루 정리 실행기가 도는 줄을 본다. */
    List<ProactiveCheck> findByTriggerAndStatusOrderByIdAsc(CheckTrigger trigger, CheckStatus status);


    /** 그 계기의 그 시각부터 시작한 살펴보기다. 하루 정리 실행기가 그날 끝난 줄을 마무리한다. */
    List<ProactiveCheck> findByTriggerAndStartedAtGreaterThanEqualOrderByIdAsc(CheckTrigger trigger, Instant since);


    /** 그 사용자의 그 계기와 상태의 마지막 살펴보기다. 모델 없이 건너뛴 줄은 뺀다. 하루 정리가 마지막으로 성공한 정리를 찾는다. */
    Optional<ProactiveCheck> findFirstByUserIdAndTriggerAndStatusAndSkippedReasonIsNullOrderByIdDesc(
        Long userId, CheckTrigger trigger, CheckStatus status);


    /** 그 사용자의 그 계기 살펴보기 가운데 그 번호 사이(양 끝은 뺀다)에서 그 상태들로 끝난 것이다. 하루 정리가 마지막 성공 뒤 끝내지 못한 실행을 찾는다. */
    List<ProactiveCheck> findByUserIdAndTriggerAndStatusInAndIdGreaterThanAndIdLessThanOrderByIdAsc(
        Long userId, CheckTrigger trigger, Collection<CheckStatus> statuses, Long after, Long before);


    /** 그 루트 실행의 살펴보기가 그 계기 가운데 하나인가. 기억 작업 트리를 가린다. */
    boolean existsByRootExecutionIdAndTriggerIn(Long rootExecutionId, Collection<CheckTrigger> triggers);


    /** 그 사용자의 그 계기 살펴보기 가운데 그 결과로 끝났고 그 줄이 아닌 것이 있는가. 첫 아침 브리핑인지 본다. */
    boolean existsByUserIdAndTriggerAndOutcomeAndIdNot(Long userId, CheckTrigger trigger, CheckOutcome outcome, Long id);


    /** 그 루트 실행 가운데 그 계기 살펴보기의 루트인 것의 번호다. 기억 판정이 아침 브리핑 루트를 뺀다. */
    @Query("select c.rootExecutionId from ProactiveCheck c where c.rootExecutionId in :rootIds and c.trigger = :trigger")
    List<Long> findRootExecutionIdsByTrigger(@Param("rootIds") Collection<Long> rootIds, @Param("trigger") CheckTrigger trigger);


    /**
     * 그 profile 의 에이전트로 그 계기와 상태의 살펴보기가 있는가. 도구 판정이 풀지 못한 session 을 막을지 정할 때 기억 정리와 프로필 처음
     * 나누기가 도는지 본다.
     */
    @Query("""
            select case when count(c) > 0 then true else false end
              from ProactiveCheck c, Agent a
             where a.id = c.agentId and a.hermesProfile = :profile and c.trigger = :trigger and c.status = :status
            """)
    boolean existsOnProfile(
        @Param("profile") String profile, @Param("trigger") CheckTrigger trigger, @Param("status") CheckStatus status);


    /** 그 사용자가 그 시각 뒤에 그 계기로 연 살펴보기 수. 사건 실행을 하루 발화 상한에 넣을 때 센다. */
    long countByUserIdAndTriggerAndStartedAtAfter(Long userId, CheckTrigger trigger, Instant after);


    /** 그 사용자가 아직 열지 않은 보고를 최근 것부터 읽는다. */
    List<ProactiveCheck> findByUserIdAndReportTextIsNotNullAndReportOpenedAtIsNullOrderByStartedAtDesc(Long userId);


    /** 그 사용자가 그 점검 대화에서 아직 열지 않은 보고. 점검 대화를 읽으면 모두 연 것으로 적는다. */
    List<ProactiveCheck> findByUserIdAndConversationIdAndReportTextIsNotNullAndReportOpenedAtIsNull(
        Long userId, Long conversationId);


    /** 그 실행 줄이 살펴보기 turn 인지. 살펴보기 트리를 가리는 데 쓴다. */
    boolean existsByRootExecutionId(Long rootExecutionId);


    Optional<ProactiveCheck> findByRootExecutionId(Long rootExecutionId);


    /** 줄 하나를 잠가 읽는다. [이어 하기] 가 짚은 일 기록을 고치기 전에 잡는다(rule-68). */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from ProactiveCheck c where c.id = :id")
    Optional<ProactiveCheck> findLockedById(@Param("id") Long id);


    /** 그 사용자의 그 계기 줄 가운데 그 실행이 루트인 것이다. [이어 하기] 가 브리핑 답에서 브리핑 줄을 찾는다. */
    Optional<ProactiveCheck> findByUserIdAndTriggerAndRootExecutionId(Long userId, CheckTrigger trigger, Long rootExecutionId);


    /** 그 점검 자리에서 돈 살펴보기 줄이다. 점검 자리는 살펴보기 하나의 자리라 보통 하나다. 승인 뒤 이어진 답의 이름표와 판정 기준 시각을 찾는다. */
    Optional<ProactiveCheck> findFirstByConversationIdOrderByIdDesc(Long conversationId);


    /** 그 점검 대화의 그 루트 session 으로 보낸 살펴보기 수. session 을 바꿀지 셀 때 쓴다. */
    long countByConversationIdAndHermesRootSessionId(Long conversationId, String hermesRootSessionId);


    /** 그 상태의 살펴보기. 기동할 때 {@code RUNNING} 으로 남은 줄을 찾는다. */
    List<ProactiveCheck> findByStatus(CheckStatus status);


    /**
     * 그 사용자와 에이전트의 그 계기 살펴보기 가운데 그 상태가 아니고 모델을 부른 마지막 것. 변화 신호의 "지난 살펴보기" 를 읽는다. 모델 없이
     * 건너뛴 줄은 지난 결과도 루트 실행도 없으므로 뺀다.
     */
    Optional<ProactiveCheck> findFirstByUserIdAndAgentIdAndStatusNotAndSkippedReasonIsNullAndTriggerInOrderByIdDesc(
        Long userId, Long agentId, CheckStatus status, Collection<CheckTrigger> triggers);


    /** 그 사용자와 에이전트의 그 계기 살펴보기 가운데 그 상태로 끝난 마지막 것. 모델 없이 건너뛴 줄은 기억을 보지 않았으므로 뺀다. 기억에서 꺼낸 최근 일의 시작 경계를 읽는다. */
    Optional<ProactiveCheck> findFirstByUserIdAndAgentIdAndStatusAndSkippedReasonIsNullAndTriggerInOrderByIdDesc(
        Long userId, Long agentId, CheckStatus status, Collection<CheckTrigger> triggers);


    /**
     * 그 사용자와 에이전트의 그 계기 살펴보기 가운데 그 시각 뒤에 시작해 보고를 남긴 것을 최근 것부터 읽는다. 입력의 "최근 보고에서 알린
     * 것" 이 보고에 담긴 알린 발견과 받아들인 문제 키를 읽는다.
     */
    List<ProactiveCheck> findByUserIdAndAgentIdAndReportTextIsNotNullAndStartedAtAfterAndTriggerInOrderByIdDesc(
        Long userId, Long agentId, Instant after, Collection<CheckTrigger> triggers);


    /**
     * 브리핑 줄에 짚은 멈춘 일을 적는다. 엔티티 저장이 이 칸을 덮지 않게 이 칸만 바꾼다(rule-68).
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ProactiveCheck c set c.resumeItems = :items where c.id = :id")
    int recordResumeItems(@Param("id") Long id, @Param("items") ResumeItems items);


    /**
     * 비서 제안 실행이 받은 카드 목록을 적는다. 아직 비어 있을 때만 한 번 적고, 엔티티 저장이 이 칸을 덮지 않는다(rule-68). 적은 줄 수를 돌려준다.
     *
     * @param keyId 봉인한 데이터 key 번호. 평문이면 null
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ProactiveCheck c set c.resultText = :text, c.resultKeyId = :keyId where c.id = :id and c.resultText is null")
    int recordResult(@Param("id") Long id, @Param("text") String text, @Param("keyId") Long keyId);


    /**
     * 살펴보기의 보고를 적는다. 엔티티 저장이 이 칸을 덮지 않는다(rule-68). 적은 줄 수를 돌려준다.
     *
     * @param keyId 봉인한 데이터 key 번호. 평문이면 null
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ProactiveCheck c set c.reportText = :text, c.reportKeyId = :keyId where c.id = :id and c.reportText is null")
    int recordReport(@Param("id") Long id, @Param("text") String text, @Param("keyId") Long keyId);


    /** 이미 적은 보고를 바꿔 적는다. 그사이 지운 보고는 되살리지 않는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ProactiveCheck c set c.reportText = :text, c.reportKeyId = :keyId where c.id = :id and c.reportText is not null")
    int replaceReport(@Param("id") Long id, @Param("text") String text, @Param("keyId") Long keyId);


    /** 그 사용자에게 그 시각부터 먼저 알린 살펴보기 수. 하루에 알리는 횟수의 상한이 읽는다. */
    long countByUserIdAndAnnouncedAtGreaterThanEqual(Long userId, Instant since);


    /** 알리기로 했다고 적는다. 엔티티 저장이 이 칸을 덮지 않는다(rule-68). */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ProactiveCheck c set c.announcedAt = :now where c.id = :id and c.announcedAt is null")
    int recordAnnounced(@Param("id") Long id, @Param("now") Instant now);


    /** 알리지 않고 아침 브리핑에 넘긴다고 적는다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ProactiveCheck c set c.heldForBriefing = true where c.id = :id and c.announcedAt is null")
    int holdForBriefing(@Param("id") Long id);


    /** 그 사용자의 넘긴 결과 가운데 그 시각부터 끝난 것을 끝난 순서로 읽는다. */
    List<ProactiveCheck> findByUserIdAndHeldForBriefingTrueAndFinishedAtGreaterThanEqualOrderByFinishedAtAscIdAsc(Long userId, Instant since);


    /** 브리핑이 받은 결과를 다음 브리핑이 다시 받지 않게 한다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("update ProactiveCheck c set c.heldForBriefing = false where c.id in :ids and c.heldForBriefing = true")
    int releaseHeld(@Param("ids") Collection<Long> ids);


    /** 그 사용자의 그 대화를 가리키는 살펴보기의 보고와 key 참조를 비운다. 비운 줄 수를 돌려준다. */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("""
            update ProactiveCheck c set c.reportText = null, c.reportKeyId = null
             where c.userId = :userId and c.conversationId = :conversationId and c.reportText is not null
            """)
    int eraseReports(@Param("userId") Long userId, @Param("conversationId") Long conversationId);


    /** 그 사용자의 브리핑 줄 가운데 {@code after} 뒤에 시작해 짚은 일을 적은 것이다. 짚었는지 볼 때 그 열쇠를 모은다. */
    default List<ResumeItems> findResumeItemsSince(Long userId, Instant after) {
        return findByUserIdAndTriggerAndStartedAtAfterAndResumeItemsIsNotNull(userId, CheckTrigger.BRIEFING, after).stream()
            .map(ProactiveCheck::resumeItems)
            .toList();
    }


    List<ProactiveCheck> findByUserIdAndTriggerAndStartedAtAfterAndResumeItemsIsNotNull(
        Long userId, CheckTrigger trigger, Instant after);


    /**
     * 지운 에이전트를 정리할 때 그 에이전트의 살펴보기를 모두 지운다. 지운 행 수를 돌려준다.
     *
     * <p>외래 키로 이 살펴보기를 가리키는 표는 없다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ProactiveCheck c where c.agentId = :agentId")
    int deleteAllOfAgent(@Param("agentId") Long agentId);


    /**
     * 사용자 정리 때 그 사용자의 먼저 살펴보기 점검을 모두 지운다(ADR-20261101 / user-purge). 지운 행 수를 돌려준다.
     *
     * <p>외래 키로 이 살펴보기를 가리키는 표는 없다. 반응 기록은 살펴보기 줄이 아니라 실행 번호로 잇는다.
     */
    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Query("delete from ProactiveCheck c where c.userId = :userId")
    int deleteAllOfUser(@Param("userId") Long userId);
}
