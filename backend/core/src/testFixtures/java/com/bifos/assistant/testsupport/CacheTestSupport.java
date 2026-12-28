package com.bifos.assistant.testsupport;

import com.bifos.assistant.shared.cache.CacheState;
import com.bifos.assistant.shared.cache.RefreshableCaches;
import java.util.List;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.springframework.context.ApplicationContext;

/** 저장소나 SQL 로 줄을 바로 고친 검사가 서버의 메모리에 남은 옛 값을 비운다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class CacheTestSupport {

    /** 지시문은 스스로 판 번호를 확인하고, 다시 읽기가 비싸 검사마다 하지 않는다. */
    private static final String INSTRUCTIONS = "instructions";


    static void clear(ApplicationContext context) {
        context.getBeanProvider(RefreshableCaches.class).ifAvailable(CacheTestSupport::clear);
    }


    /** 지시문을 뺀 캐시를 모두 비운다. */
    public static void clear(RefreshableCaches caches) {
        List<String> names = caches.list().stream().map(CacheState::name).filter(name -> !INSTRUCTIONS.equals(name)).toList();
        names.forEach(caches::refresh);
    }
}
