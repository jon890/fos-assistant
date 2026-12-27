package com.bifos.assistant.testsupport;

import java.util.Optional;
import javax.sql.DataSource;

/** 비서 DB 말고 검사가 함께 쓰는 DB 다. 빈으로 두면 {@link DatabaseCleanupListener} 가 검사마다 함께 되돌린다. */
public interface ExtraTestDatabase {

    /** 그 컨텍스트가 이 DB 를 쓰지 않으면 비어 있다. */
    Optional<DataSource> dataSource();
}
