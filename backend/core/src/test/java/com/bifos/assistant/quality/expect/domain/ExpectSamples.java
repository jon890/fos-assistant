package com.bifos.assistant.quality.expect.domain;

import com.bifos.assistant.quality.domain.EvalBundle.EvalQuestion;
import com.bifos.assistant.quality.domain.EvalBundle.EvalTurn;
import com.bifos.assistant.quality.domain.EvalBundle.PassRule;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.json.JsonMapper;

/** 항목 테스트가 함께 쓰는 문항과 통과 규칙이다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class ExpectSamples {

    public static final PassRule RATIO = new PassRule(PassRule.RATIO, null);
    public static final PassRule ANSWER_QUALITY = new PassRule(PassRule.ANSWER_QUALITY, null);
    private static final JsonMapper JSON = JsonMapper.builder().disable(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES).build();


    /** 차례를 묶음 파일의 모양으로 적은 문항이다. */
    public static EvalQuestion question(String turns, EvalExpect expect) {
        List<EvalTurn> read = JSON.readValue(turns, new TypeReference<List<EvalTurn>>() {
        });
        return new EvalQuestion("q", "tag", read, expect, false);
    }


    /** 글 하나만 보내는 문항이다. */
    public static EvalQuestion plain(EvalExpect expect) {
        return question("[{\"text\": \"물어요\"}]", expect);
    }


    /** 이 종류의 동작을 하는 문항이다. */
    public static EvalQuestion acting(String type) {
        return question("[{\"text\": \"물어요\", \"actions\": [{\"type\": \"" + type + "\"}]}]", EvalExpect.NONE);
    }
}
