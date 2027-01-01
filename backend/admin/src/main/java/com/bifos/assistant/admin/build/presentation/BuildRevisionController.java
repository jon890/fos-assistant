package com.bifos.assistant.admin.build.presentation;

import com.bifos.assistant.admin.build.application.BuildRevisionService;
import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.fasterxml.jackson.annotation.JsonInclude;
import lombok.RequiredArgsConstructor;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** 관리자에게 이번 요청에 답한 백엔드의 빌드 커밋만 보인다. */
@RestController
@RequestMapping("/api/v1/admin/build-revision")
@RequiredArgsConstructor
public class BuildRevisionController {
    private final CurrentUserProvider currentUser;
    private final BuildRevisionService revision;


    @GetMapping
    public ResponseEntity<BuildRevisionView> read() {
        currentUser.requireAdmin();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(new BuildRevisionView(revision.sourceCommit()));
    }


    /** 빌드 기록을 알 수 없어도 빈 응답이 아니라 null 을 보인다. */
    public record BuildRevisionView(@JsonInclude(JsonInclude.Include.ALWAYS) @Nullable String sourceCommit) {
    }
}
