package com.bifos.assistant.crypto.infra;

import com.bifos.assistant.crypto.domain.KeyEncryptionKeys;
import com.bifos.assistant.crypto.domain.SecretPrefix;
import com.bifos.assistant.crypto.domain.ServerSecretRecord;
import com.bifos.assistant.crypto.domain.ServerSecrets;
import com.bifos.assistant.crypto.domain.entity.ServerSecret;
import com.bifos.assistant.crypto.infra.repository.ServerSecretRepository;
import com.bifos.assistant.shared.cache.RefreshableCache;
import com.bifos.assistant.shared.cache.RefreshableCaches;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.IntSupplier;
import java.util.function.ToIntFunction;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * 서버 비밀값을 KEK 로 바로 감싸 {@code server_secret} 에 둔다(ADR-20261120 / server-secret).
 *
 * <p>AAD 는 {@code server_secret:<이름>} 이다. 암호문을 다른 이름의 줄로 옮기면 풀리지 않는다.
 *
 * <p>푼 값은 공통 캐시에 둔다. 쓰기는 부른 쪽 트랜잭션이 커밋된 뒤(트랜잭션이 없으면 저장 직후) 그 이름을 비운다. 시간이 지나도 비우지 않는다. 다른 프로세스가 쓴
 * 값은 관리자가 다시 읽게 해야 보인다. 다시 읽기 API 는 담은 수만 내고 이름과 값은 내지 않는다.
 *
 * <p>로그에는 이름과 사용자 번호, 예외 클래스 이름만 남긴다. 값과 앞부분은 남기지 않는다.
 */
@Component
@Slf4j
public class DatabaseServerSecrets implements ServerSecrets {

    private static final String AAD_PREFIX = "server_secret:";

    private final ServerSecretRepository rows;
    private final KeyEncryptionKeys keks;

    /** 이름마다 푼 값. 비어 있음도 담는다 */
    private final RefreshableCache<String, Optional<String>> values;


    public DatabaseServerSecrets(ServerSecretRepository rows, KeyEncryptionKeys keks, RefreshableCaches caches) {
        this.rows = rows;
        this.keks = keks;
        this.values = caches.createWithoutExpiry("server-secrets", name -> rows.findById(name).flatMap(this::open));
    }


    @Override
    public boolean available() {
        return keks.available();
    }


    @Override
    public Optional<String> read(String name) {
        return values.get(name);
    }


    @Override
    public Optional<ServerSecretRecord> find(String name) {
        return rows.findById(name).map(DatabaseServerSecrets::record);
    }


    @Override
    public List<ServerSecretRecord> findByPrefix(String namePrefix) {
        return rows.findByNameStartingWithOrderByNameAsc(namePrefix).stream().map(DatabaseServerSecrets::record).toList();
    }


    @Override
    public boolean exists(String name) {
        return rows.existsById(name);
    }


    @Override
    public void write(String name, String value, Map<String, String> meta, Long updatedBy) {
        if (value == null || value.isEmpty()) {
            throw new IllegalArgumentException("server secret value is empty");
        }
        if (!keks.available()) {
            throw new ApiException(ErrorCode.SECRET_STORE_UNAVAILABLE, "KEK is not configured");
        }
        String sealed = keks.wrap(value.getBytes(StandardCharsets.UTF_8), aad(name));
        ServerSecret row = rows.findById(name).orElseGet(() -> ServerSecret.named(name));
        row.seal(keks.activeKeyId(), sealed, SecretPrefix.of(value), meta, updatedBy);
        rows.save(row);
        values.changing(name);
        log.info("server secret written name={} by={}", name, updatedBy);
    }


    @Override
    public void clear(String name, Long updatedBy) {
        ServerSecret row = rows.findById(name).orElseGet(() -> ServerSecret.named(name));
        row.clear(updatedBy);
        rows.save(row);
        values.changing(name);
        log.info("server secret cleared name={} by={}", name, updatedBy);
    }


    /**
     * 활성 KEK 가 아닌 KEK 로 감싼 줄을 다시 감싼다. 기동 때 {@code DataKeyRewrapper} 가 부른다. 바꾼 시각과 사람은 그대로 둔다.
     *
     * @param eachInTransaction 줄 하나의 갱신을 자기 트랜잭션에서 돌리고 바꾼 줄 수를 그대로 돌려주는 함수. 풀지 못한 줄과 갱신이 실패한 줄은 건너뛰고 수만 센다
     *
     * @return 다시 감싼 줄 수. 읽은 뒤 관리자가 바꾸거나 지워 건너뛴 줄은 넣지 않는다
     */
    public int rewrapStale(ToIntFunction<IntSupplier> eachInTransaction) {
        if (!keks.available()) {
            return 0;
        }
        int rewrapped = 0;
        int missing = 0;
        int failed = 0;
        for (ServerSecret row : rows.findByKekIdNotAndKekIdIsNotNull(keks.activeKeyId())) {
            if (!keks.has(row.kekId())) {
                missing++;
                continue;
            }
            try {
                byte[] value = keks.unwrap(row.kekId(), row.sealedValue(), aad(row.name()));
                String sealed = keks.wrap(value, aad(row.name()));
                String kekId = keks.activeKeyId();
                // 줄마다 따로 커밋한다. 한 줄의 DB 오류가 앞서 다시 감싼 줄까지 되돌리지 않게 한다.
                // 읽은 뒤 바뀌거나 지워진 줄은 0 이다. 새 값은 이미 활성 KEK 로 감쌌거나 비어 있어 건너뛴다.
                rewrapped += eachInTransaction.applyAsInt(() -> rows.rewrap(row.name(), row.sealedValue(), kekId, sealed));
            } catch (RuntimeException ex) {
                // 한 줄이 풀리지 않아도 나머지 줄은 다시 감싼다. 이름과 예외 종류만 남긴다.
                log.warn("server secret cannot be rewrapped name={} exception={}", row.name(), ex.getClass().getName());
                failed++;
            }
        }
        if (rewrapped > 0) {
            log.info("서버 비밀값을 활성 KEK 로 다시 감쌌다 rewrapped={}", rewrapped);
        }
        if (missing > 0) {
            log.warn("KEK 파일에 없는 옛 KEK 로 감싼 서버 비밀값이 있다. 그 값은 읽지 못한다 count={}", missing);
        }
        if (failed > 0) {
            log.warn("다시 감싸지 못한 서버 비밀값이 있다 count={}", failed);
        }
        values.refresh();
        return rewrapped;
    }


    private Optional<String> open(ServerSecret row) {
        if (!row.set()) {
            return Optional.empty();
        }
        try {
            return Optional.of(new String(keks.unwrap(row.kekId(), row.sealedValue(), aad(row.name())), StandardCharsets.UTF_8));
        } catch (RuntimeException ex) {
            log.warn("server secret cannot be opened name={} exception={}", row.name(), ex.getClass().getName());
            return Optional.empty();
        }
    }


    private static byte[] aad(String name) {
        return (AAD_PREFIX + name).getBytes(StandardCharsets.UTF_8);
    }


    private static ServerSecretRecord record(ServerSecret row) {
        return new ServerSecretRecord(row.name(), row.set(), row.prefix(), row.meta(), row.updatedBy(), row.updatedAt());
    }
}
