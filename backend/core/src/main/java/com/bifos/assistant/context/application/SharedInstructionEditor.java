package com.bifos.assistant.context.application;

import com.bifos.assistant.context.application.InstructionRows.Row;
import com.bifos.assistant.context.application.InstructionRows.Version;
import com.bifos.assistant.context.application.dto.DefaultChangeAction;
import com.bifos.assistant.context.application.dto.InstructionScope;
import com.bifos.assistant.context.application.dto.InstructionSectionKey;
import com.bifos.assistant.context.application.dto.SharedInstructionSection;
import com.bifos.assistant.context.application.dto.SharedInstructionState;
import com.bifos.assistant.context.application.dto.SharedInstructionVersion;
import com.bifos.assistant.shared.auth.CurrentUser;
import com.bifos.assistant.shared.error.ApiException;
import com.bifos.assistant.shared.error.ErrorCode;
import com.bifos.assistant.user.application.service.InstallationSettingStore;
import com.bifos.assistant.user.application.UserDisplayNameService;
import com.bifos.assistant.user.domain.entity.InstallationSetting;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 관리자가 자기 그룹의 공통 지침 절을 읽고, 저장하고, 이력의 버전이나 기본값으로 되돌리고, 기본값 바뀜을 처리한다
 * ({@code docs/features/admin/shared-instructions/design.md} 의 「쓰기 규칙」 과 「관리자 API」). 실행 조립은 {@link SharedInstructions} 가 맡는다.
 *
 * <p>글을 DB 로 옮긴 절은 {@link StoredInstructionSections} 가 읽고 쓴다. 지금은 모든 절이 그렇다. 아래는 그룹마다 고치는 절의 규칙이고 해당하는 절이 없다.
 *
 * <p>모든 쓰기는 한 트랜잭션에서 절의 줄을 잠그고 읽어 화면이 읽은 {@code revision} 과 비교한 뒤 쓴다(rule-68). 줄이 없는 절의 첫 저장 둘이 겹치면
 * 잠글 줄이 없어 중복 key 나 deadlock 으로 한쪽이 실패하고, 트랜잭션 바깥에서 충돌로 바꾼다. 저장 로그에는 본문을 남기지 않는다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class SharedInstructionEditor {

    private final InstallationSettingStore settings;
    private final SharedInstructions sharedInstructions;
    private final UserDisplayNameService names;
    private final StoredInstructionSections storedSections;
    private final TransactionTemplate transactions;
    private final Clock clock;


    /** 쓰기 하나가 지금 줄과 기본값으로 다음 줄을 정한다. 쓰지 않으면 받은 줄을 그대로 돌려준다. */
    @FunctionalInterface
    private interface Change {
        Row apply(Row current, String currentDefault, Instant now);
    }


    /**
     * 관리자 그룹의 모든 절을 절 목록 순서로 읽는다. 이력은 넣지 않는다.
     *
     * @throws ApiException 관리자가 아니면 {@code FORBIDDEN}, 읽지 못한 줄이 있으면 {@code SHARED_INSTRUCTION_UNREADABLE}
     */
    public List<SharedInstructionSection> list(CurrentUser admin) {
        requireAdmin(admin);
        Map<String, String> rows = settings.readByPrefix(admin.groupId(), InstallationSetting.INSTRUCTION_PREFIX);
        Map<Long, String> people = names.namesInGroup(admin.groupId());
        return InstructionSections.all().stream()
            .map(section -> section.stored()
                ? storedSections.view(section, false)
                : view(section, decode(admin.groupId(), section, rows.get(section.key().settingKey())), people, false))
            .toList();
    }


    /**
     * 그 범위의 실행에 들어가는 공통 지침 전체 글이다. 실행 조립과 같은 함수로 만든다(설계 DECISION9). 실행마다 바뀌는 지시와 기억 구역은 넣지 않는다.
     *
     * @throws ApiException 관리자가 아니면 {@code FORBIDDEN}, 읽지 못한 줄이 있으면 {@code SHARED_INSTRUCTION_UNREADABLE}. 실행은 그 절을 기본값으로
     * 조립하지만 미리보기는 목록 읽기처럼 오류로 올린다(설계 「실패와 일관성」)
     */
    public String preview(CurrentUser admin, InstructionScope scope) {
        requireAdmin(admin);
        Map<String, String> rows = settings.readByPrefix(admin.groupId(), InstallationSetting.INSTRUCTION_PREFIX);
        for (InstructionSections.Section section : unmoved()) {
            decode(admin.groupId(), section, rows.get(section.key().settingKey()));
        }
        return sharedInstructions.compose(admin.groupId(), rows, scope);
    }


    /**
     * 한 절을 이력과 함께 읽는다.
     *
     * @throws ApiException 관리자가 아니면 {@code FORBIDDEN}, 그 절의 줄을 읽지 못하면 {@code SHARED_INSTRUCTION_UNREADABLE}
     */
    public SharedInstructionSection section(CurrentUser admin, InstructionSectionKey key) {
        requireAdmin(admin);
        InstructionSections.Section section = InstructionSections.of(key);
        if (section.stored()) {
            return storedSections.view(section, true);
        }
        Row row = settings.read(admin.groupId(), key.settingKey())
            .map(raw -> decode(admin.groupId(), section, raw))
            .orElse(null);
        return view(section, row, names.namesInGroup(admin.groupId()), true);
    }


    /**
     * 본문을 저장한다. 정규화한 본문이 지금 글과 같으면 쓰지 않는다. 지금 기본값과 같으면 고친 절로 남기지 않고 기본값으로 되돌린 것과 같게 다룬다(스펙
     * DECISION17).
     *
     * @throws ApiException 빈 글이면 {@code SHARED_INSTRUCTION_BLANK}, {@code revision} 이 다르면 {@code SHARED_INSTRUCTION_CONFLICT}
     */
    public SharedInstructionSection save(CurrentUser admin, InstructionSectionKey key, String body, long revision) {
        requireAdmin(admin);
        String normalized = normalize(body);
        if (normalized.isBlank()) {
            throw new ApiException(ErrorCode.SHARED_INSTRUCTION_BLANK, "shared instruction body is blank");
        }
        if (InstructionSections.of(key).stored()) {
            return writeStored(admin, key, section -> storedSections.save(section, normalized, revision, admin.id()));
        }
        return write(admin, key, revision, (current, currentDefault, now) -> {
            if (current.modified() && normalized.equals(current.body())) {
                return current;
            }
            if (normalized.equals(currentDefault)) {
                return current.modified() ? current.withVersion(null, currentDefault, admin.id(), now, null, null) : current;
            }
            return current.withVersion(normalized, currentDefault, admin.id(), now, null, null);
        });
    }


    /**
     * 이력의 버전이나 기본값으로 되돌린다. 이력 버전으로 되돌리기는 지금 글과 같아도 새 버전을 남긴다(스펙 REQ5).
     *
     * @param toRevision 되돌릴 버전. null 이면 기본값으로 되돌린다
     * @throws ApiException 이력에 없는 번호면 {@code SHARED_INSTRUCTION_VERSION_NOT_FOUND}
     */
    public SharedInstructionSection restore(CurrentUser admin, InstructionSectionKey key, Long toRevision, long revision) {
        requireAdmin(admin);
        if (toRevision == null) {
            return changeDefault(admin, key, DefaultChangeAction.ADOPT, revision);
        }
        if (InstructionSections.of(key).stored()) {
            return writeStored(admin, key, section -> storedSections.restore(section, toRevision, revision, admin.id()));
        }
        return write(admin, key, revision, (current, currentDefault, now) -> {
            Version target = current.findVersion(toRevision)
                .orElseThrow(() -> new ApiException(ErrorCode.SHARED_INSTRUCTION_VERSION_NOT_FOUND, "no such version"));
            String restored = target.body() == null || target.body().equals(currentDefault) ? null : target.body();
            return current.withVersion(restored, currentDefault, admin.id(), now, toRevision, null);
        });
    }


    /**
     * 기본값 바뀜을 처리한다. {@code ADOPT} 는 상태와 관계없이 고친 절을 기본값으로 되돌린다. {@code KEEP} 은 기본값이 바뀐 절의 기준만 지금 기본값으로
     * 옮기고 {@code revision} 을 올리지 않는다(설계 「쓰기 규칙」).
     */
    public SharedInstructionSection changeDefault(
        CurrentUser admin, InstructionSectionKey key, DefaultChangeAction action, long revision) {
        requireAdmin(admin);
        if (InstructionSections.of(key).stored()) {
            return writeStored(admin, key, section -> storedSections.changeDefault(section, action, revision, admin.id()));
        }
        return write(admin, key, revision, (current, currentDefault, now) -> {
            if (!current.modified()) {
                return current;
            }
            if (action == DefaultChangeAction.ADOPT) {
                return current.withVersion(null, currentDefault, admin.id(), now, null, null);
            }
            return currentDefault.equals(current.baseDefault()) ? current : current.keptAt(currentDefault);
        });
    }


    /**
     * 배포로 고친 글이 새 기본값과 글자까지 같아진 절을 기본값 상태로 바꾼다(설계 「기본값을 따라잡은 절」). 기동 때 한 번 돈다. 실패는 경고만 남기고 기동을
     * 멈추지 않는다.
     */
    @EventListener(ApplicationReadyEvent.class)
    public void catchUpDefaults() {
        try {
            for (Long groupId : settings.groupsWithPrefix(InstallationSetting.INSTRUCTION_PREFIX)) {
                Map<String, String> rows = settings.readByPrefix(groupId, InstallationSetting.INSTRUCTION_PREFIX);
                for (InstructionSections.Section section : unmoved()) {
                    String raw = rows.get(section.key().settingKey());
                    if (raw != null && InstructionRows.decode(raw).filter(row -> caughtUp(row, section)).isPresent()) {
                        catchUp(groupId, section);
                    }
                }
            }
        } catch (RuntimeException ex) {
            log.warn("shared instruction catch-up failed error={}", ex.getClass().getSimpleName());
        }
    }


    private void catchUp(Long groupId, InstructionSections.Section section) {
        try {
            transactions.executeWithoutResult(status -> settings.readForUpdate(groupId, section.key().settingKey())
                .flatMap(InstructionRows::decode)
                .filter(row -> caughtUp(row, section))
                .ifPresent(row -> {
                    Row next = row.withVersion(null, section.defaultBody(), null, now(), null, InstructionRows.DEFAULT_CAUGHT_UP);
                    settings.write(groupId, section.key().settingKey(), next.encode());
                    log.info(
                        "shared instruction caught up with default groupId={} section={} revision={}",
                        groupId,
                        section.key(),
                        next.revision());
                }));
        } catch (RuntimeException ex) {
            log.warn(
                "shared instruction catch-up failed groupId={} section={} error={}",
                groupId,
                section.key(),
                ex.getClass().getSimpleName());
        }
    }


    private static boolean caughtUp(Row row, InstructionSections.Section section) {
        return row.modified() && row.body().equals(section.defaultBody());
    }


    /** 글이 아직 코드의 기본값과 그룹 설정 줄에 있는 절이다. */
    private static List<InstructionSections.Section> unmoved() {
        return InstructionSections.all().stream().filter(section -> !section.stored()).toList();
    }


    private SharedInstructionSection writeStored(CurrentUser admin, InstructionSectionKey key, Consumer<InstructionSections.Section> change) {
        try {
            change.accept(InstructionSections.of(key));
        } catch (PessimisticLockingFailureException ex) {
            throw conflict();
        }
        return section(admin, key);
    }


    private SharedInstructionSection write(CurrentUser admin, InstructionSectionKey key, long revision, Change change) {
        InstructionSections.Section section = InstructionSections.of(key);
        Long groupId = admin.groupId();
        // 줄이 없던 절에 새 줄을 넣는 쓰기인지 기록한다. 중복 key 는 그 첫 저장끼리 겹쳤을 때만 충돌로 바꾼다
        AtomicBoolean firstWrite = new AtomicBoolean(false);
        try {
            transactions.executeWithoutResult(status -> {
                Optional<String> raw = settings.readForUpdate(groupId, key.settingKey());
                firstWrite.set(raw.isEmpty());
                Row current = raw.map(value -> decode(groupId, section, value)).orElseGet(Row::empty);
                if (current.revision() != revision) {
                    throw conflict();
                }
                Row next = change.apply(current, section.defaultBody(), now());
                if (next == current) {
                    return;
                }
                if (firstWrite.get()) {
                    // 줄을 다시 읽고 고르는 write 는 그 사이 다른 첫 저장이 넣은 줄을 덮을 수 있어 넣기만 한다
                    settings.insert(groupId, key.settingKey(), next.encode());
                } else {
                    settings.write(groupId, key.settingKey(), next.encode());
                }
                log.info("shared instruction written groupId={} section={} revision={}", groupId, key, next.revision());
            });
        } catch (PessimisticLockingFailureException ex) {
            // 잠금을 기다리다 deadlock 이나 시간 초과로 졌다. 다른 쓰기가 먼저 했으므로 다시 읽게 한다
            throw conflict();
        } catch (DataIntegrityViolationException ex) {
            if (!firstWrite.get()) {
                throw ex;
            }
            throw conflict();
        }
        return section(admin, key);
    }


    private SharedInstructionSection view(
        InstructionSections.Section section, Row row, Map<Long, String> people, boolean withVersions) {
        String defaultBody = section.defaultBody();
        boolean modified = row != null && row.modified();
        SharedInstructionState state = !modified
            ? SharedInstructionState.DEFAULT
            : defaultBody.equals(row.baseDefault()) ? SharedInstructionState.MODIFIED : SharedInstructionState.DEFAULT_CHANGED;
        List<SharedInstructionVersion> versions = row == null
            ? List.of()
            : row.versions().stream().map(version -> version(version, people)).toList();
        SharedInstructionVersion last = versions.isEmpty() ? null : versions.getFirst();
        return new SharedInstructionSection(
            section.key(),
            section.title(),
            section.scopeList(),
            section.warning(),
            modified ? row.body() : defaultBody,
            defaultBody,
            state,
            row == null ? 0 : row.revision(),
            state == SharedInstructionState.DEFAULT_CHANGED ? row.baseDefault() : null,
            last == null ? null : last.savedByName(),
            last == null ? null : last.savedAt(),
            last == null ? null : last.reason(),
            section.qualityBundles(),
            section.stored(),
            withVersions ? versions : List.of());
    }


    private static SharedInstructionVersion version(Version version, Map<Long, String> people) {
        return new SharedInstructionVersion(
            version.revision(),
            version.body(),
            version.savedBy(),
            version.savedBy() == null ? null : people.get(version.savedBy()),
            version.savedAt() == null ? null : Instant.parse(version.savedAt()),
            version.restoredFrom(),
            version.reason());
    }


    private static Row decode(Long groupId, InstructionSections.Section section, String raw) {
        if (raw == null) {
            return null;
        }
        return InstructionRows.decode(raw).orElseThrow(() -> {
            log.warn("shared instruction unreadable groupId={} section={}", groupId, section.key());
            return new ApiException(ErrorCode.SHARED_INSTRUCTION_UNREADABLE, "shared instruction row is unreadable");
        });
    }


    /** 줄바꿈을 {@code \n} 으로 맞추고 끝의 공백과 빈 줄을 지운다. 앞의 공백과 본문 안은 그대로 둔다(설계 DECISION6). */
    static String normalize(String body) {
        if (body == null) {
            return "";
        }
        return body.replace("\r\n", "\n").replace('\r', '\n').stripTrailing();
    }


    private static void requireAdmin(CurrentUser user) {
        if (!user.isAdmin()) {
            throw new ApiException(ErrorCode.FORBIDDEN, "this action is limited to the group admin");
        }
    }


    private static ApiException conflict() {
        return new ApiException(ErrorCode.SHARED_INSTRUCTION_CONFLICT, "shared instruction changed since it was read");
    }


    private Instant now() {
        return clock.instant().truncatedTo(ChronoUnit.MICROS);
    }
}
