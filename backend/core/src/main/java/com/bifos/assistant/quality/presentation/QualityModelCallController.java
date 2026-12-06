package com.bifos.assistant.quality.presentation;

import com.bifos.assistant.mcp.application.dto.McpPrincipal;
import com.bifos.assistant.quality.application.EvalRuns;
import com.bifos.assistant.quality.application.dto.ModelCallNotice;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/** 인증된 profile이 보낸 순번을 저장한 뒤에만 성공으로 응답한다. */
@RestController
@RequiredArgsConstructor
public class QualityModelCallController {

    private final EvalRuns runs;


    @PostMapping(ModelCallNotice.PATH)
    public ResponseEntity<Void> receive(@AuthenticationPrincipal Object principal, @RequestBody ModelCallNotice notice) {
        if (!(principal instanceof McpPrincipal mcp) || !notice.verifiedWith(mcp.tokenHash())) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).build();
        }
        return runs.receiveModelCall(mcp.profileName(), notice) ? ResponseEntity.noContent().build() : ResponseEntity.notFound().build();
    }
}
