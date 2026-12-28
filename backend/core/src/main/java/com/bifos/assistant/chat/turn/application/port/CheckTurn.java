package com.bifos.assistant.chat.turn.application.port;

import com.bifos.assistant.chat.modelchoice.application.dto.SharedQuotaDecision;
import com.bifos.assistant.chat.turn.application.dto.CheckAnswer;
import com.bifos.assistant.instruction.domain.InstructionSet;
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


    /**
     * 이 살펴보기의 글을 만든 지시문 한 벌이다. 공통 지침도 같은 한 벌로 만들어 실행 기록의 판이 하나가 된다. null 이면 공통 지침을 지금 판으로 만든다
     * (ADR-20261226 / instructions-in-db).
     */
    default InstructionSet instructionSet() {
        return null;
    }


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


    /** 사람이 단추로 연 살펴보기인가. 하루 한도를 다 썼을 때 새 요청으로 볼지 사람 없는 실행으로 볼지를 정한다. */
    boolean startedByPerson();


    /** 품질 평가가 연 살펴보기인가. 참이면 하루 한도에서 뺀다. 빠뜨리면 평가가 한도에 들므로 기본값을 두지 않는다. */
    boolean evaluation();


    /** 살펴보기를 열기 전에 본 하루 한도의 판정이다. null 이면 turn 이 판정한다. */
    default SharedQuotaDecision quota() {
        return null;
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


    /** 시간이나 도구 호출 상한으로 멈춘 까닭이다. 실행 줄의 오류 코드로 남는다. 사용자가 멈췄거나 멈추지 않았으면 null 이다. */
    default String stopReason() {
        return null;
    }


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


    /** 공통 지침에 공용 playbook 의 사이트 목록을 넣을지다. 연결한 서비스만 말해야 하는 아침 브리핑만 거짓이다. */
    default boolean listsPlaybooks() {
        return true;
    }


    /** 대화방의 날 바뀜 판정을 받고 요약 단락을 입력 앞에 붙일지다. 기본 대화에서 도는 아침 브리핑만 참이다. */
    default boolean rollsRoom() {
        return false;
    }
}
