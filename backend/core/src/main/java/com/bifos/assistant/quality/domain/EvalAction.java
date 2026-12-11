package com.bifos.assistant.quality.domain;

import com.bifos.assistant.quality.domain.type.ActionTiming;
import com.bifos.assistant.quality.domain.type.EvalActionType;

/**
 * 차례 앞뒤의 화면 단추 동작 하나다. 칸은 종류마다 다르고 묶음을 읽을 때 검사한다(docs/features/admin/eval-screen-actions/design.md 의 「차례 동작」).
 *
 * @param when 차례를 보내기 전({@code before})인지 뒤({@code after})인지. 없으면 뒤다
 * @param press {@code follow-up-confirm} 의 단추. {@code done} 은 「끝냄」, {@code keep} 은 「끝내지 않기」 다
 * @param pick {@code ask-answer} 가 고를 선택지. {@code recommended}, {@code notRecommended}, 1부터 센 번호 가운데 하나다
 * @param text {@code ask-answer} 가 직접 쓸 답. {@code pick} 과 함께 적지 않는다
 * @param name {@code workspace-import} 가 가져올 작업 폴더 맨 위의 파일 이름. 문항 글이 비서에게 그 이름으로 만들라고 적는다
 * @param action {@code task-knowledge-review} 의 단추. {@code archive} 는 「보관」, {@code merge} 는 「합치기」 다
 * @param item {@code task-knowledge-review} 가 누를 요령. 문항 준비({@code setup.taskKnowledge})의 몇 번째(1부터) 요령인지다
 * @param target {@code merge} 가 합칠 곳. 준비의 몇 번째(1부터) 요령인지다
 * @param content {@code merge} 가 합친 뒤의 본문
 */
public record EvalAction(
    EvalActionType type, ActionTiming when, String press, String pick, String text, String name, String action, Integer item, Integer target,
    String content) {


    public static final String DONE = "done";
    public static final String KEEP = "keep";
    public static final String RECOMMENDED = "recommended";
    public static final String NOT_RECOMMENDED = "notRecommended";
    public static final String ARCHIVE = "archive";
    public static final String MERGE = "merge";

    public EvalAction {
        when = when == null ? ActionTiming.AFTER : when;
    }


    /** 할 일 카드와 질문 카드의 동작이다. 파일, 요령 칸은 비어 있다. */
    public EvalAction(EvalActionType type, ActionTiming when, String press, String pick, String text) {
        this(type, when, press, pick, text, null, null, null, null, null);
    }


    /** 칸을 하나도 읽지 않는 종류의 동작이다. */
    public static EvalAction of(EvalActionType type, ActionTiming when) {
        return new EvalAction(type, when, null, null, null);
    }


    /** 문항을 실행할 때 가져오기 이름을 실제 작업 폴더 파일 이름으로 채운다. */
    public EvalAction withName(String fileName) {
        return new EvalAction(type, when, press, pick, text, fileName, action, item, target, content);
    }
}
