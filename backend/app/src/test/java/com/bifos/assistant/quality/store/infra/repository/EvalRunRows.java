package com.bifos.assistant.quality.store.infra.repository;

import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.QualityRunKind;
import com.bifos.assistant.quality.store.infra.EvalDatabase;
import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.test.util.AopTestUtils;
import org.springframework.test.util.ReflectionTestUtils;

/** 검사만 하는 일이다. 운영의 저장소는 줄을 지우지 않고 모든 줄을 한 번에 읽지도 않는다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class EvalRunRows {

    public static List<QualityRun> all(EvalRunStore store) {
        return Arrays.stream(QualityRunKind.values())
            .flatMap(kind -> Stream.concat(store.findRunning(kind).stream(), store.findEnded(kind).stream()))
            .toList();
    }


    public static void clear(EvalRunStore store) {
        EvalDatabase database = (EvalDatabase)ReflectionTestUtils.getField(AopTestUtils.<EvalRunStore>getTargetObject(store), "database");
        database.query(jdbc -> jdbc.sql("delete from eval_item").update());
        database.query(jdbc -> jdbc.sql("delete from eval_start_receipt").update());
        database.query(jdbc -> jdbc.sql("delete from eval_run").update());
    }
}
