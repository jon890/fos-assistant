package com.bifos.assistant.quality.store.infra;

import com.bifos.assistant.testsupport.ExtraTestDatabase;
import java.util.Optional;
import javax.sql.DataSource;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.test.util.ReflectionTestUtils;

/** 검사가 평가 DB 에 남긴 줄을 공통 정리가 비서 DB 와 함께 되돌리게 한다. 운영 코드는 평가 DB 의 접속을 내주지 않으므로 검사만 꺼내 본다. */
@Component
@RequiredArgsConstructor
class EvalDatabaseCleanup implements ExtraTestDatabase {

    private final EvalDatabase database;


    @Override
    public Optional<DataSource> dataSource() {
        return database.open() ? Optional.ofNullable((DataSource)ReflectionTestUtils.getField(database, "source")) : Optional.empty();
    }
}
