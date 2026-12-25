package com.bifos.assistant.proactive.check.domain;

import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** 보고를 저장할 JSON 글로 쓰고 읽는다. 봉인은 {@code CheckReports} 가 맡는다. 읽지 못한 값은 호출자에게 저장 오류로 전한다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class CheckReportJsonConverter {

    // 셸 호출 수가 없던 옛 보고의 기본형 칸은 0으로 읽는다.
    private static final JsonMapper JSON = JsonMapper.builder()
        .disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)
        .build();


    public static String write(CheckReport report) {
        if (report == null) {
            return null;
        }
        try {
            return JSON.writeValueAsString(report);
        } catch (JacksonException ex) {
            throw new IllegalStateException("cannot write check report", ex);
        }
    }


    public static CheckReport read(String json) {
        if (json == null) {
            return null;
        }
        return JSON.readValue(json, CheckReport.class);
    }
}
