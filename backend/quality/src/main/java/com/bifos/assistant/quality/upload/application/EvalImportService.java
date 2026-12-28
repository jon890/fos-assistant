package com.bifos.assistant.quality.upload.application;

import com.bifos.assistant.quality.application.EvalBundles;
import com.bifos.assistant.quality.domain.EvalResult;
import com.bifos.assistant.quality.domain.QualityRun;
import com.bifos.assistant.quality.domain.type.EvalRunSource;
import com.bifos.assistant.quality.question.domain.DefinitionKey;
import com.bifos.assistant.quality.question.domain.StoredBody;
import com.bifos.assistant.quality.question.infra.repository.EvalDefinitionStore;
import com.bifos.assistant.quality.store.infra.repository.EvalRunStore;
import com.bifos.assistant.quality.upload.application.dto.EvalImport;
import com.bifos.assistant.quality.upload.application.dto.ImportedEval;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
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
    private final EvalDefinitionStore definitions;


    /**
     * @param groupId 인증값이 묶인 그룹
     * @throws ApiException 같은 번호로 다른 내용을 이미 받았으면 {@code QUALITY_EVAL_IMPORT_CONFLICT}. 다른 그룹이 쓴 번호도 같다
     */
    public ImportedEval receive(Long groupId, EvalImport received) {
        QualityRun run = QualityRun.uploaded(groupId, received.externalKey(), received.commitSha(), received.startedAt(), received.finishedAt(),
            versioned(received));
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


    /** 문항마다 돌린 글의 버전을 적는다. 묶음과 문항, 글이 모두 맞는 버전이 없으면 비워 둔다. 나중에 그 글이 배포돼도 지난 줄은 고치지 않는다. */
    private EvalResult versioned(EvalImport received) {
        List<String> sent = received.definitionHashes().stream().flatMap(Optional::stream).distinct().toList();
        Map<DefinitionKey, Integer> versions = new HashMap<>();
        for (StoredBody stored : definitions.findQuestionVersions(sent)) {
            // 앞 버전부터 오므로 같은 글로 되돌린 문항은 나중 버전이 남는다
            EvalBundles.questionIds(stored.body().node())
                .forEach(question -> versions.put(new DefinitionKey(stored.bundle(), question, stored.body().hash()), stored.version()));
        }
        Iterator<Optional<String>> hashes = received.definitionHashes().iterator();
        return received.result().withItems(item -> item.withDefinitionVersion(
            hashes.next().map(hash -> versions.get(new DefinitionKey(item.bundle(), item.question(), hash))).orElse(null)));
    }


    private Optional<ImportedEval> existing(QualityRun run) {
        return runs.findByKey(EvalRunSource.LOCAL, run.externalKey()).map(stored -> {
            if (!same(stored, run)) {
                throw new ApiException(ErrorCode.QUALITY_EVAL_IMPORT_CONFLICT, "the external key was used for another result");
            }
            return new ImportedEval(stored.publicId(), false);
        });
    }


    /** 버전은 받은 내용이 아니라 받은 때의 문항에서 찾은 값이라 견주지 않는다. 그 사이 글이 배포됐어도 같은 결과다. */
    private static boolean same(QualityRun stored, QualityRun run) {
        return stored.groupId().equals(run.groupId()) && stored.startedAt().equals(run.startedAt()) && stored.finishedAt().equals(run.finishedAt())
            && Objects.equals(stored.commitSha(), run.commitSha()) && withoutVersions(stored).equals(withoutVersions(run));
    }


    private static EvalResult withoutVersions(QualityRun run) {
        return run.evalResult().withItems(item -> item.withDefinitionVersion(null));
    }
}
