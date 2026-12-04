package com.bifos.assistant.worklog.presentation;

import com.bifos.assistant.shared.auth.CurrentUserProvider;
import com.bifos.assistant.worklog.application.WorkLogQueries;
import com.bifos.assistant.worklog.application.dto.WorkLogPage;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** 작업 기록 화면이 목록과 원문을 따로 읽는다. 관리자를 포함해 요청자의 기록만 볼 수 있다. */
@RestController
@RequestMapping("/api/v1/work-log")
@RequiredArgsConstructor
public class WorkLogController {

    private final CurrentUserProvider currentUser;
    private final WorkLogQueries logs;


    @GetMapping
    public ResponseEntity<WorkLogPage> page(
        @RequestParam(required = false) Long agentId,
        @RequestParam(required = false) WorkLogKind kind,
        @RequestParam(required = false) UUID cursor,
        @RequestParam(defaultValue = "50") int limit) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
            .body(logs.page(currentUser.require().id(), agentId, kind, cursor, limit));
    }


    @GetMapping("/{publicId}/raw")
    public ResponseEntity<String> raw(@PathVariable UUID publicId) {
        return logs.raw(currentUser.require().id(), publicId)
            .map(raw -> ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.APPLICATION_JSON).body(raw))
            .orElseGet(() -> ResponseEntity.status(HttpStatus.NOT_FOUND).cacheControl(CacheControl.noStore()).build());
    }
}
