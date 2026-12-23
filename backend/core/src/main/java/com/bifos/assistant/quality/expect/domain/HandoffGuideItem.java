package com.bifos.assistant.quality.expect.domain;

import java.util.List;

/** 비서 글이 적힌 열린 로그인 넘기기가 있는지 본다. */
public final class HandoffGuideItem extends ExpectItem<Boolean> {

    public HandoffGuideItem() {
        super(ExpectKeys.HANDOFF_GUIDE);
    }


    @Override
    public List<String> misses(Boolean expected, ExpectSource source) {
        return source.handoffGuide() ? List.of() : List.of("NO_HANDOFF_GUIDE:-");
    }


    /** 평가 사용자는 로그인을 마칠 수 없다. 맡긴 일이 띄운 로그인 카드가 열려 있을 때 판정한다. */
    @Override
    public boolean judgedWhileOpen() {
        return true;
    }
}
