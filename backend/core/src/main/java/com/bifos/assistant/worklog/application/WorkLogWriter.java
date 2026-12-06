package com.bifos.assistant.worklog.application;

import com.bifos.assistant.crypto.domain.KeyOwner;
import com.bifos.assistant.crypto.domain.OwnedTextCipher;
import com.bifos.assistant.crypto.domain.SealedText;
import com.bifos.assistant.shared.util.Sha256;
import com.bifos.assistant.worklog.application.dto.WorkLogContext;
import com.bifos.assistant.worklog.application.dto.WorkLogEntry;
import com.bifos.assistant.worklog.domain.WorkLogUnavailable;
import com.bifos.assistant.worklog.domain.entity.WorkLog;
import com.bifos.assistant.worklog.infra.WorkLogRepository;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/**
 * 작업 기록 한 줄을 쓰는 단 하나의 길이다(ADR-20261203 / work-log).
 *
 * <p>부르는 쪽은 실행 직전에 부르고, 예외가 나면 그 동작을 하지 않고 실패로 답한다. 부르는 쪽 트랜잭션에 참여하므로 그 트랜잭션이 되돌려지면
 * 줄도 남지 않는다. 트랜잭션 없이 부르면 이 메서드의 트랜잭션에서 커밋된다. 같은 키의 줄이 이미 있으면 새 줄 없이 그 줄을 돌려준다.
 *
 * <p>원문은 주인의 데이터 key 로 봉인한다. 봉인하지 못하면 원문 없이 쓰지 않고 {@link WorkLogUnavailable} 을 던진다(스펙 DECISION30).
 */
@Service
@RequiredArgsConstructor
public class WorkLogWriter {

    /** 원문을 통째로 남기는 상한이다. 넘으면 앞부분과 전체 길이, SHA-256 만 남긴다. */
    static final int RAW_LIMIT_BYTES = 64 * 1024;
    private static final int TARGET_CHARS = 255;
    private static final int SUMMARY_CHARS = 500;
    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final WorkLogRepository logs;
    private final OwnedTextCipher cipher;
    private final Clock clock;


    /**
     * @return 쓴 줄이나 같은 키로 이미 있던 줄
     * @throws WorkLogUnavailable 원문을 봉인하지 못했을 때
     */
    @Transactional
    public WorkLog record(WorkLogEntry entry) {
        WorkLogContext context = entry.context();
        Optional<WorkLog> existing = logs.findByUserIdAndSourceKey(context.userId(), entry.sourceKey());
        if (existing.isPresent()) {
            return existing.get();
        }
        SealedText sealed = entry.raw() == null ? null : seal(context.userId(), entry.sourceKey(), pack(entry));
        return logs.saveAndFlush(WorkLog.started(
            context.userId(),
            context.agentId(),
            context.agentName(),
            context.conversationPublicId(),
            context.executionId(),
            entry.kind(),
            clip(entry.target(), TARGET_CHARS),
            clip(entry.summary(), SUMMARY_CHARS),
            entry.sourceKey(),
            clock.instant(),
            sealed == null ? null : sealed.content(),
            sealed == null ? null : sealed.keyId()));
    }


    /** 원문의 AAD 다. 사용자와 키가 같아야 풀린다. 다른 사용자의 줄로 옮긴 암호문은 풀리지 않는다. */
    public static String aad(Long userId, String sourceKey) {
        return "work_log:user:" + userId + ":source:" + sourceKey;
    }


    private SealedText seal(Long userId, String sourceKey, String plain) {
        try {
            if (!cipher.enabled()) {
                throw new WorkLogUnavailable("data encryption is disabled");
            }
            return cipher.seal(KeyOwner.user(userId), aad(userId, sourceKey), plain)
                .filter(value -> value.keyId() != null && value.content() != null && !value.content().isBlank())
                .orElseThrow(() -> new WorkLogUnavailable("work log raw was not sealed"));
        } catch (IllegalStateException ex) {
            throw ex instanceof WorkLogUnavailable unavailable ? unavailable : new WorkLogUnavailable("data key is unavailable");
        }
    }


    /**
     * 봉인할 글이다. 상한 안이면 {@code {"text": 원문}}, 넘으면 {@code {"head": 앞부분, "bytes": 전체 바이트 수, "sha256": 전체의 해시}} 다.
     * 앞부분은 UTF-8 글자 중간에서 자르지 않는다.
     */
    static String pack(String raw) {
        return pack(raw, null, null);
    }


    /** 부르는 쪽이 이미 앞부분만 받았으면 그 전체 길이와 해시를 그대로 남긴다(셸 명령, 설계 「셸 명령 원문의 전달」). */
    private static String pack(WorkLogEntry entry) {
        return pack(entry.raw(), entry.rawBytes(), entry.rawSha256());
    }


    private static String pack(String raw, Long totalBytes, String totalSha256) {
        byte[] bytes = raw.getBytes(StandardCharsets.UTF_8);
        Map<String, Object> packed = new LinkedHashMap<>();
        if (totalBytes != null) {
            packed.put("head", bytes.length <= RAW_LIMIT_BYTES ? raw : head(bytes));
            packed.put("bytes", totalBytes);
            packed.put("sha256", totalSha256);
        } else if (bytes.length <= RAW_LIMIT_BYTES) {
            packed.put("text", raw);
        } else {
            packed.put("head", head(bytes));
            packed.put("bytes", bytes.length);
            packed.put("sha256", Sha256.hex(raw));
        }
        return JSON.writeValueAsString(packed);
    }


    private static String head(byte[] bytes) {
        try {
            return StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.IGNORE)
                .onUnmappableCharacter(CodingErrorAction.IGNORE)
                .decode(ByteBuffer.wrap(bytes, 0, RAW_LIMIT_BYTES))
                .toString();
        } catch (CharacterCodingException ex) {
            throw new IllegalStateException("work log raw head", ex);
        }
    }


    private static String clip(String value, int max) {
        return value.length() <= max ? value : value.substring(0, max);
    }
}
