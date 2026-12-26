package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import java.util.List;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/**
 * 기대 항목 하나다. 묶음을 읽을 때의 형식 검사와, 문항이 끝난 뒤 대화에서 볼 것을 읽어 판정하는 일을 함께 갖는다. 묶음 읽기와 실행기, 판정기는 항목 목록을 차례로 돌리기만 한다.
 *
 * <p>항목은 {@link ExpectKeys} 에 칸을 더하고 이 클래스를 이어받아 만든 뒤 {@code ExpectItems} 의 목록에 넣는다. 문항에 적은 항목만 부르므로 {@code expected} 는 칸의
 * 빈 값이 아니다.
 *
 * @param <T> 칸에 적는 값의 타입
 */
@Getter
@Accessors(fluent = true)
@RequiredArgsConstructor
public abstract class ExpectItem<T> {

    private final ExpectKey<T> key;


    /** 값만 보고 알 수 있는 틀린 점이다. 없으면 null 이다. 문항 이름 뒤에 붙는 문구로 쓴다. */
    public String problem(T expected) {
        return null;
    }


    /** 문항의 차례와 묶음의 통과 규칙에 맞지 않는 점이다. 없으면 null 이다. 판정이 늘 미달이거나 쓰이지 않아 조용히 통과하는 문항을 막는다. */
    public String misplaced(T expected, EvalQuestion question, PassRule pass) {
        return null;
    }


    /** 대화에서 볼 것을 읽어 기대와 어긋난 것을 {@code 코드:대상} 으로 낸다. 답 본문은 담지 않는다. */
    public abstract List<String> misses(T expected, ExpectSource source);


    /** 이 어긋남이 문항을 미달로 만드는가. 거짓이면 결과에 남기기만 한다. */
    public boolean fails(String miss) {
        return true;
    }


    /** 이 항목 하나만 적은 문항을 받는가. */
    public boolean enough() {
        return true;
    }


    /**
     * 맡긴 일이 열린 채로 판정하는 항목인가. 참이면 실행기는 맡긴 일이 끝나지 않아도 이 항목이 채워지면 더 기다리지 않고, 문항을 비울 때 남은 일을 멈춘다.
     */
    public boolean judgedWhileOpen() {
        return false;
    }
}
