package com.bifos.assistant.quality.expect.domain;

import java.util.List;

/** 맡은 에이전트가 저장한 보고의 확인 여부를 본다. 답의 글이 아니라 저장된 칸을 본다. 미달의 대상은 {@code <기대>/<실제>} 다. */
public final class ReportVerifiedItem extends ExpectItem<String> {

    /** 확인 여부를 적은 보고가 없음을 뜻한다. */
    private static final String NONE = "none";


    public ReportVerifiedItem() {
        super(ExpectKeys.REPORT_VERIFIED);
    }


    @Override
    public String problem(String expected) {
        return List.of(NONE, "true", "false").contains(expected) ? null : "has an unknown reportVerified " + expected;
    }


    @Override
    public List<String> misses(String expected, ExpectSource source) {
        String observed = source.reportVerified() == null ? NONE : source.reportVerified().toString();
        return expected.equals(observed) ? List.of() : List.of("REPORT_VERIFIED:" + expected + "/" + observed);
    }
}
