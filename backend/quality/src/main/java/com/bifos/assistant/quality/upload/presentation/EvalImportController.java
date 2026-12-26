package com.bifos.assistant.quality.upload.presentation;

import com.bifos.assistant.quality.upload.application.EvalImportReader;
import com.bifos.assistant.quality.upload.application.EvalImportService;
import com.bifos.assistant.quality.upload.application.EvalImportTokens;
import com.bifos.assistant.quality.upload.application.dto.ImportedEval;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * 로컬에서 돌린 평가 결과를 받는다. 사용자 JWT 가 아니라 결과 올리기만 할 수 있는 인증값으로 부른다. 경로는 보안 설정에서 열려 있고 이 controller 가 본문을
 * 읽기 전에 직접 인증한다.
 */
@RestController
@RequiredArgsConstructor
public class EvalImportController {

    private final EvalImportTokens tokens;
    private final EvalImportReader reader;
    private final EvalImportService imports;


    @PostMapping(value = "/internal/eval-imports", consumes = MediaType.APPLICATION_JSON_VALUE)
    public ResponseEntity<EvalImportResponse> receive(HttpServletRequest request) throws IOException {
        Long groupId = tokens.authenticate(request.getHeader("Authorization"));
        ImportedEval imported = imports.receive(groupId, reader.read(body(request)));
        return ResponseEntity.status(imported.created() ? HttpStatus.CREATED : HttpStatus.OK).body(new EvalImportResponse(imported.publicId()));
    }


    /** 한도보다 한 바이트만 더 읽어 넘는지 본다. 길이를 적지 않은 본문도 메모리에 다 올리지 않는다. */
    private static byte[] body(HttpServletRequest request) throws IOException {
        byte[] body = request.getInputStream().readNBytes(EvalImportReader.MAX_BYTES + 1);
        if (body.length > EvalImportReader.MAX_BYTES) {
            throw new ApiException(ErrorCode.QUALITY_EVAL_IMPORT_TOO_LARGE, "the eval import body is too large");
        }
        return body;
    }
}
