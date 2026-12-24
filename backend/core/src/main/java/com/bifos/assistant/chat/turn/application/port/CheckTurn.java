package com.bifos.assistant.chat.turn.application.port;

import com.bifos.assistant.chat.turn.application.dto.CheckAnswer;
import java.util.List;
import java.util.Set;

/**
 * 먼저 살펴보기 turn 하나에서 살펴보기만의 일을 맡는 port 다(ADR-080).
 *
 * <p>{@code chat} 은 {@code proactive} 를 import 하지 않는다. {@code proactive} 가 이 인터페이스를 구현해
 * {@link ChatService#runProactiveCheck} 에 넘긴다. 살펴보기 한 번마다 새 구현을 만든다.
 */
public interface CheckTurn {

    /** Hermes 에 보내는 {@code instructions} 끝에 붙일 Control Plane 지시다. */
    String instructions();


    /** Hermes 입력이다. 처음 부를 때 만들고 다시 불리면 같은 값을 돌려준다. */
    String input();


    /** turn 을 시작할 때 남기는 알림 줄의 글이다. */
    String startNotice();


    /** 사람이 직접 시작한 살펴보기만 시작 알림 줄을 남긴다. */
    default boolean notifyStart() {
        return true;
    }


    /** 사용자가 없을 때 돌아 바깥 서비스를 보기만 하는 살펴보기인가. 사용자가 단추를 눌러 연 살펴보기는 거짓이다. */
    default boolean viewOnly() {
        return true;
    }


    /** 품질 평가가 연 살펴보기인가. 평가 실행기가 발화한 아침 브리핑만 참이다. */
    default boolean evaluation() {
        return false;
    }


    /** 이번 살펴보기를 새 session 으로 시작할지다. */
    boolean renewSession();


    /** 살펴보기 turn 의 실행 줄이 생긴 직후에 불린다. */
    void started(Long executionId, String hermesRootSessionId);


    /** 이 turn 의 {@code tool.started} 마다 스트림을 읽는 스레드에서 불린다. 막히지 않게 곧바로 돌아온다. */
    void toolStarted(Long executionId);


    /** 성공한 답을 대화에 남길 글로 바꾼다. */
    CheckAnswer answer(Long executionId, String output);


    /** 멈췄을 때 남기는 알림 줄의 글이다. null 이면 줄을 남기지 않는다. */
    String stoppedNotice();


    /**
     * 멈춘 turn 뒤에 그 대화의 대기 줄을 멈춰 둘지다. 사용자가 멈췄으면 참이고, Control Plane 이 상한으로 멈췄으면 거짓이다. 거짓이면 대기
     * 메시지가 그대로 다음 turn 으로 간다.
     */
    boolean holdPendingOnStop();


    /** 하루 정리 실행이면 그 실행이 다루는 collection 집합이다. 조립이 이 집합의 개인 기억만 넣는다. 다른 살펴보기는 null 이다. */
    default Set<String> memoryCollections() {
        return null;
    }


    /** 지시문 끝에 맡길 수 있는 에이전트 구역을 넣을지다. 다른 에이전트에 맡기는 아침 브리핑만 참이다. */
    default boolean delegates() {
        return false;
    }


    /** 브리핑을 시작할 때 고른 맡길 곳이다. */
    default List<String> delegateCodes() {
        return List.of();
    }


    /** 실행 입력에 "작업 폴더" 단락을 넣을지다. 하루 정리, 프로필 처음 나누기, 비서 제안은 거짓이다. */
    default boolean readsWorkFolder() {
        return true;
    }


    /** 대화방의 날 바뀜 판정을 받고 요약 단락을 입력 앞에 붙일지다. 기본 대화에서 도는 아침 브리핑만 참이다. */
    default boolean rollsRoom() {
        return false;
    }
}
