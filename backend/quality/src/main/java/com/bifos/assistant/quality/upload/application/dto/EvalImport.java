package com.bifos.assistant.quality.upload.application.dto;

import com.bifos.assistant.quality.domain.EvalResult;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * 확인을 마친 로컬 결과다. 저장할 모양이고 문항의 버전만 아직 비어 있다.
 *
 * @param definitionHashes {@code result} 의 문항과 같은 순서로, 돌린 글의 해시다. 보내지 않은 문항은 비어 있다
 */
public record EvalImport(
    UUID externalKey,
    Instant startedAt,
    Instant finishedAt,
    String commitSha,
    EvalResult result,
    List<Optional<String>> definitionHashes) {

    public EvalImport {
        definitionHashes = List.copyOf(definitionHashes);
    }
}
