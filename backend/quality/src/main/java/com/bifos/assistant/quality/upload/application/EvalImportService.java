package com.bifos.assistant.quality.upload.application;

import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.EvalRunSource;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.quality.upload.application.dto.EvalImport;
import com.bifos.assistant.quality.upload.application.dto.ImportedEval;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;

/** 확인을 마친 로컬 결과를 평가 DB 에 한 번만 저장한다. 온 곳은 늘 {@code LOCAL} 이라 요청이 운영 결과인 척할 수 없다. */
@Service
@RequiredArgsConstructor
public class EvalImportService {

    private final EvalRunStore runs;


    /**
     * @param groupId 인증값이 묶인 그룹
     * @throws ApiException 같은 번호로 다른 내용을 이미 받았으면 {@code QUALITY_EVAL_IMPORT_CONFLICT}. 다른 그룹이 쓴 번호도 같다
     */
    public ImportedEval receive(Long groupId, EvalImport received) {
        QualityRun run = QualityRun.uploaded(groupId, received.externalKey(), received.commitSha(), received.startedAt(), received.finishedAt(),
            received.result());
        Optional<ImportedEval> before = existing(run);
        if (before.isPresent()) {
            return before.get();
        }
        try {
            return new ImportedEval(runs.save(run).publicId(), true);
        } catch (DuplicateKeyException ex) {
            // 같은 결과가 함께 올라와 유일 제약이 하나만 남겼다
            return existing(run).orElseThrow(() -> ex);
        }
    }


    private Optional<ImportedEval> existing(QualityRun run) {
        return runs.findByKey(EvalRunSource.LOCAL, run.externalKey()).map(stored -> {
            if (!same(stored, run)) {
                throw new ApiException(ErrorCode.QUALITY_EVAL_IMPORT_CONFLICT, "the external key was used for another result");
            }
            return new ImportedEval(stored.publicId(), false);
        });
    }


    private static boolean same(QualityRun stored, QualityRun run) {
        return stored.groupId().equals(run.groupId()) && stored.startedAt().equals(run.startedAt()) && stored.finishedAt().equals(run.finishedAt())
            && Objects.equals(stored.commitSha(), run.commitSha()) && stored.evalResult().equals(run.evalResult());
    }
}
