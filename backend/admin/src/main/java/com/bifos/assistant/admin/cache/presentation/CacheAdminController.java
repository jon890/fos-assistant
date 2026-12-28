package com.bifos.assistant.admin.cache.presentation;

import com.bifos.assistant.admin.cache.presentation.CacheAdminDtos.CacheListView;
import com.bifos.assistant.admin.cache.presentation.CacheAdminDtos.CacheRefreshView;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.shared.cache.RefreshableCaches;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.jspecify.annotations.Nullable;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 관리자가 DB 를 직접 고친 뒤 서버를 다시 띄우지 않고, 메모리에 둔 설정과 글을 다시 읽게 하는 경로다. 담은 값과 열쇠는 내지 않는다. */
@Slf4j
@RestController
@RequestMapping("/api/v1/admin/caches")
@RequiredArgsConstructor
public class CacheAdminController {

    private final RefreshableCaches caches;
    private final CurrentUserProvider currentUser;


    @GetMapping
    public CacheListView list() {
        currentUser.requireAdmin();
        return CacheListView.of(caches.list());
    }


    /** @param name 다시 읽을 캐시. 없으면 모두다 */
    @PostMapping("/refresh")
    public CacheRefreshView refresh(@RequestParam(required = false) @Nullable String name) {
        CurrentUser admin = currentUser.requireAdmin();
        CacheRefreshView view = CacheRefreshView.of(caches.refresh(name));
        log.info("caches refreshed name={} by={} kept={}", name == null ? "all" : name, admin.id(), view.kept());
        return view;
    }
}
