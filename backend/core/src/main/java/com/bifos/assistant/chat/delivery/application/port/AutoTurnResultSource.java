package com.bifos.assistant.chat.delivery.application.port;

import com.bifos.assistant.chat.delivery.application.dto.AutoTurnResult;
import com.bifos.assistant.chat.delivery.application.dto.ResultOrigin;
import java.time.Instant;
import java.util.List;
import java.util.Map;

/**
 * 위임 결과 말고 자동 turn 으로 대화에 전할 결과를 내는 쪽이다(ADR-040, ADR-050).
 *
 * <p>{@code chat} 은 구현을 모른다. 승인한 동작의 결과처럼 다른 패키지가 가진 결과를 이 모양으로 받아, 위임 결과와
 * 같은 자동 turn 에 모아 전한다. 따로 열면 연속 상한을 두 배로 쓴다. 구현이 하나도 없어도 깨우기는 돈다.
 */
public interface AutoTurnResultSource {

    /**
     * 전달 묶음의 항목에 적는 출처 이름이다(ADR-075). 40자 안의 대문자 이름이다.
     *
     * <p>{@code "DELEGATION"} 은 위임 결과가 쓰므로 쓰지 못한다. 구현마다 다른 이름이어야 한다. 한 결과는
     * {@code (출처 이름, 결과 이름)} 으로 가리키고 {@link #markDelivered} 가 한 묶음에만 들게 한다.
     */
    String source();


    /** 그 대화에 아직 전하지 않은 결과다. 생긴 순서다. */
    List<AutoTurnResult> undelivered(Long conversationId);


    /**
     * 그 대화에 아직 전하지 않은 결과의 이름이다. 깨울지와 같은 결과인지 볼 때 쓴다. 결과 글을 만드는 비용이 큰 구현은 이름만 읽게 덮어쓴다. 기본은
     * {@link #undelivered} 의 이름이다.
     */
    default List<String> undeliveredKeys(Long conversationId) {
        return undelivered(conversationId).stream().map(AutoTurnResult::key).toList();
    }


    /**
     * 아직 전하지 않은 결과만 전했다고 적고 적은 줄 수를 돌려준다. 알림 줄을 저장하는 트랜잭션 안에서 부른다.
     *
     * <p>이미 전한 결과는 세지 않는다. 부르는 쪽은 그 수가 서로 다른 열쇠의 수와 다르면 트랜잭션을 되돌린다. 한 결과가 두
     * 묶음에 들지 않게 막는 것이 이 수다(ADR-075).
     *
     * @param keys {@link AutoTurnResult#key()} 들
     * @return 이 호출이 전했다고 적은 결과 수
     */
    int markDelivered(List<String> keys, Instant now);


    /**
     * 이미 전한 결과를 열쇠로 다시 읽는다. 사용자가 결과를 다시 전달할 때 부른다(ADR-075).
     *
     * <p>그 대화와 그 사용자의 결과만 {@code keys} 의 순서로 낸다. 없거나 남의 것이거나 읽지 못하는 열쇠는 뺀다. 결과를 낸
     * 쪽의 일(외부 호출)은 다시 하지 않고 저장된 결과만 읽는다.
     *
     * @param keys 전달 묶음의 항목에 적힌 결과 이름들
     */
    List<AutoTurnResult> resultsFor(Long conversationId, Long userId, List<String> keys);


    /**
     * 자동 turn 을 열지 않고 사용자가 다음 메시지를 보낼 때 그 turn 입력에 넣을 결과다. 생긴 순서다.
     *
     * <p>{@link #undelivered} 와 겹치지 않는다. 넣은 결과는 {@link #markDelivered} 로 전했다고 적어 두 번 넣지 않는다. 사용자가 중지한
     * 답이 맡긴 하위 작업의 결과가 여기 든다(ADR-20261117 / native-delegation-wake). 기본은 없다.
     */
    default List<AutoTurnResult> carriedIntoUserTurn(Long conversationId) {
        return List.of();
    }


    /**
     * 그 결과들을 맡긴 실행이나 메시지와 성공 여부다. 그 대화와 그 사용자의 결과만 낸다. 결과 하나가 여러 줄이면 줄마다 낸다. 할 일에서 시작한 일의 결과인지
     * 거슬러 찾을 때 쓴다. 밝히지 않는 출처는 비어 있고, 그 결과로는 할 일을 끝내지 못한다.
     *
     * @param keys 전달 묶음의 항목에 적힌 결과 이름들
     */
    default List<ResultOrigin> originsOf(Long conversationId, Long userId, List<String> keys) {
        return List.of();
    }


    /** 전하지 않은 결과가 있는 대화들이다. 기동할 때 훑는다. */
    List<Long> conversationsWithUndelivered();


    /**
     * 첫 시도의 알림 줄을 저장한 같은 트랜잭션에서 결과 key 마다 그 결과의 알림 줄 번호로 부른다. 다시 전달에서는 부르지 않는다.
     *
     * <p>결과 도착 줄과 출처를 이어 두어야 하는 구현만 쓴다(ADR-20261117 / native-delegation-wake). 기본은 아무것도 하지 않는다.
     *
     * @param messageIdByKey {@link AutoTurnResult#key()} 마다 저장한 알림 줄의 번호
     */
    default void noticesSaved(Map<String, Long> messageIdByKey) {
    }


    /**
     * 참이면 이 출처의 결과는 다른 결과와 섞지 않고 하나씩 혼자 한 turn 으로 전한다. 일 하나에 결과 답 하나다(docs/features/agent/multi-task-card/design.md 의
     * 「일 하나의 결과 답」). 다음 결과는 그 turn 이 닫힌 뒤 다음 turn 으로 연다. 기본은 거짓이다.
     */
    default boolean separate() {
        return false;
    }


    /** 그 결과를 전하는 묶음의 {@code work_id} 에 적을 일 번호다. 일이 아닌 결과는 null 이다. */
    default Long workIdOf(String key) {
        return null;
    }


    /**
     * 자동 turn 을 열 수 없을 때(깨우기 꺼짐, 대화 에이전트 꺼짐이나 지움, 자동 turn 상한) 부른다. 결과를 기다리게 두지 않는 출처만 구현한다. 전하지 않은
     * 결과를 전했다고 적고 실행 없는 실패 묶음으로 남겨 사용자가 다시 전달로 받게 한다. 기본은 아무것도 하지 않아 결과가 기다린다.
     *
     * @param errorCode 열 수 없던 까닭
     */
    default void abandon(Long conversationId, String errorCode) {
    }
}
