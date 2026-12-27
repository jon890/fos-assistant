package com.bifos.assistant.worklog.application;

import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.worklog.application.dto.WorkLogPage;
import com.bifos.assistant.worklog.application.dto.WorkLogPage.Entry;
import com.bifos.assistant.worklog.application.port.VisibleWorkLogEntries;
import com.bifos.assistant.worklog.domain.type.WorkLogKind;
import com.bifos.assistant.worklog.infra.repository.WorkLogReadRepository;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** 요청자 본인의 작업 기록만 읽는다. */
@Service
@RequiredArgsConstructor
@Transactional(readOnly = true)
public class WorkLogQueries {

    private static final int MAX_LIMIT = 100;

    private final WorkLogReadRepository logs;
    private final VisibleWorkLogEntries visibleEntries;
    private final OwnedTextCipher cipher;


    public WorkLogPage page(Long userId, Long agentId, WorkLogKind kind, UUID cursor, int limit) {
        if (limit < 1 || limit > MAX_LIMIT || (agentId != null && agentId < 1)) {
            throw new ApiException(ErrorCode.VALIDATION_FAILED, "work log filters are not valid");
        }
        List<Entry> selected = visibleEntries.page(userId, agentId, kind, cursor, PageRequest.of(0, limit + 1));
        boolean hasNext = selected.size() > limit;
        List<Entry> items = hasNext ? selected.subList(0, limit) : selected;
        return new WorkLogPage(items, hasNext ? items.getLast().publicId() : null, cursor == null ? logs.agents(userId) : List.of());
    }


    /** 소유권을 확인한 다음에만 기록을 쓸 때의 주인과 AAD로 원문을 푼다. */
    public Optional<String> raw(Long userId, UUID publicId) {
        return logs.findByUserIdAndPublicIdAndRawErasedAtIsNull(userId, publicId)
            .filter(log -> log.rawKeyId() != null && log.rawSealed() != null)
            .flatMap(log -> cipher.open(log.rawKeyId(), KeyOwner.user(userId),
                WorkLogWriter.aad(userId, log.sourceKey()), log.rawSealed()));
    }
}
