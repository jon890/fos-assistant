package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import java.util.List;

/** 마지막 답의 뜻이다. 모델 호출이라 다른 항목을 모두 채운 답만 실행기가 판정 모델에 묻는다. 여기서는 형식만 본다. */
public final class MeaningItem extends ExpectItem<String> {

    /** 답의 뜻이 다르다. 대상은 판정 모델이 적은 짧은 까닭이다. */
    public static final String CODE = "MEANING";
    private static final String UNSUPPORTED = "has an unsupported meaning";


    public MeaningItem() {
        super(ExpectKeys.MEANING);
    }


    @Override
    public String problem(String expected) {
        return expected.isBlank() ? UNSUPPORTED : null;
    }


    /** 답변 품질 기준은 이 칸을 읽지 않는다. 적으면 판정에 쓰이지 않아 조용히 통과한다. */
    @Override
    public String misplaced(String expected, EvalQuestion question, PassRule pass) {
        return pass.answerQuality() ? UNSUPPORTED : null;
    }


    @Override
    public List<String> misses(String expected, ExpectSource source) {
        return List.of();
    }
}
