package com.bifos.assistant.quality.expect.domain;

import java.util.ArrayList;
import java.util.List;

/** 화면 도구를 쓴 실행이 모두 브라우저 공통 요령을 먼저 읽었는지 본다. */
public final class BrowserGuideFirstItem extends ExpectItem<Boolean> {

    private static final String GUIDE = "playbook:browser#all";
    private static final String NOT_READ_FIRST = "GUIDE_NOT_READ_FIRST:";
    /** 실행 기록에 실제 이름이 없는 중계 호출이 있어 판정하지 못했다. 평가 환경의 기록 누락을 모델의 건너뜀으로 세지 않으려고 미달로 세지 않고 남기기만 한다. */
    private static final String UNDECIDED = "GUIDE_UNDECIDED:";


    public BrowserGuideFirstItem() {
        super(ExpectKeys.BROWSER_GUIDE_FIRST);
    }


    @Override
    public List<String> misses(Boolean expected, ExpectSource source) {
        List<String> verdicts = source.conversation().guideVerdicts();
        List<String> misses = new ArrayList<>();
        if (verdicts.isEmpty()) {
            misses.add(NOT_READ_FIRST + "no-screen-tool");
        } else if (verdicts.contains("SKIPPED")) {
            misses.add(NOT_READ_FIRST + GUIDE);
        }
        if (verdicts.contains("UNDECIDED")) {
            misses.add(UNDECIDED + GUIDE);
        }
        return misses;
    }


    @Override
    public boolean fails(String miss) {
        return !miss.startsWith(UNDECIDED);
    }


    /** 요령을 읽은 것만으로는 무엇을 답했는지 모른다. 다른 기대와 함께 적어야 한다. */
    @Override
    public boolean enough() {
        return false;
    }
}
