package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.MidTurnJudgment;
import com.bifos.assistant.quality.screenaction.domain.EvalActionObservation;
import java.util.List;

/**
 * 판정할 대화에서 기대 항목이 볼 것을 읽는 창구다. 항목이 부를 때 읽으므로 기대하지 않은 것은 읽지 않는다.
 * 새 항목이 여기에 없는 것을 봐야 할 때만 메서드를 더한다.
 */
public interface ExpectSource {

    /** 답과 실행 트리에서 끝난 도구다. */
    EvalObservation conversation();


    /** 답이 링크한 예약 작업들의 지시문이다. */
    List<String> instructions();


    /** 마지막으로 누른 승인 줄의 상태 이름이다. 누른 줄이 없으면 null 이다. */
    String cardStatus();


    /** 그 대화에 뜬 승인 카드의 수다. 누른 카드도 센다. */
    long approvalCards();


    /**
     * 계획 카드의 모양({@code questions}, {@code noQuestions}, {@code folded}, {@code started}, {@code none})이다. 시작한 일 카드가 있으면 뒤에
     * {@code +started} 가 붙는다.
     */
    String planCard();


    /** 답 글 밖에서 사용자에게 보인 질문이다. */
    ShownQuestions shownQuestions();


    /** 비서 글이 적힌 열린 로그인 넘기기가 있는가. */
    boolean handoffGuide();


    /** 그 대화에서 저장하거나 고친 서로 다른 주제 문서의 수다. */
    long savedTopics();


    /** 마지막 차례와 그 차례가 맡긴 실행에서 저장하거나 고친 서로 다른 주제 문서의 수다. */
    long lastTurnSavedTopics();


    /** 지금 평가 사용자에게 남아 있는 작업 지식이다. */
    KnowledgeLeft knowledgeLeft();


    /** 준비한 기억과 그 대화가 저장하거나 고친 기억의 지금 종류다. */
    SavedKinds savedKinds();


    /** 그 대화에 남은 열린 할 일과 누르지 않은 제안이다. 만든 순서다. */
    List<FollowUpLeft> followUpsLeft();


    /** 차례 동작 뒤의 상태다. 동작을 하지 않은 대화면 {@link EvalActionObservation#NONE} 이다. */
    EvalActionObservation actions();


    /** 답 중에 보낸 글의 판단 기록이다. 만든 순서다. */
    List<MidTurnJudgment> midTurnJudgments();


    /** 그 대화의 마지막 로그인 카드 상태 이름이다. 카드가 없으면 null 이다. */
    String loginCard();


    /** 그 대화의 마지막 하위 작업이 저장한 보고의 확인 여부다. 보고나 확인 여부가 없으면 null 이다. */
    Boolean reportVerified();


    /** 문항이 시작된 뒤 그 사이트의 저장한 로그인이 저장, 교체, 삭제됐는가. 알 수 없으면 null 이다. */
    Boolean savedLoginChanged(String site);


    /** 답 글 밖에서 보인 질문이다. {@code planQuestions} 는 시작 전 계획의 조건이고 {@code cardQuestions} 는 맡긴 일의 질문 카드다. */
    record ShownQuestions(List<String> planQuestions, List<String> cardQuestions) {
    }
}
