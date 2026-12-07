package com.bifos.assistant.chat.artifact.application;

import com.bifos.assistant.chat.artifact.application.dto.ArtifactVaultDeletionResult;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.util.ArrayList;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/** 여러 보관본을 각자의 트랜잭션에서 지우고 용량을 다시 읽는다. */
@Service
@Slf4j
@RequiredArgsConstructor
public class ArtifactVaultBulkDeletion {

    private static final int MAX_IDS = 100;

    private final ArtifactVaultService vault;
    private final ArtifactVaultFinder finder;


    /** 이미 없거나 지울 권한이 없는 번호는 지운 것으로 처리한다. */
    @Transactional(propagation = Propagation.NOT_SUPPORTED)
    public ArtifactVaultDeletionResult delete(Long ownerUserId, List<Long> ids) {
        List<Long> distinctIds = ids.stream().distinct().toList();
        if (distinctIds.isEmpty() || distinctIds.size() > MAX_IDS) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "ids must contain between 1 and 100 distinct ids");
        }
        List<Long> deleted = new ArrayList<>();
        List<Long> failed = new ArrayList<>();
        for (Long id : distinctIds) {
            try {
                vault.deleteOne(ownerUserId, id);
                deleted.add(id);
            } catch (RuntimeException ex) {
                failed.add(id);
                log.warn("could not delete a kept file userId={} artifactId={} error={}", ownerUserId, id, ex.getClass().getSimpleName());
            }
        }
        return new ArtifactVaultDeletionResult(deleted, failed, finder.usage(ownerUserId));
    }
}
