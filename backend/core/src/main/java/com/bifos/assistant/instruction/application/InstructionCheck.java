package com.bifos.assistant.instruction.application;

import com.bifos.assistant.instruction.domain.IncompleteInstructionsException;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionDocument;
import com.bifos.assistant.instruction.domain.InstructionId;
import com.bifos.assistant.instruction.domain.InstructionPlan;
import com.bifos.assistant.instruction.domain.StoredInstruction;
import com.bifos.assistant.instruction.infra.InstructionColumns;
import com.bifos.assistant.instruction.infra.repository.InstructionRepository;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 이 이미지가 지금 DB 로 뜰 수 있는지 배포하기 전에 읽기만 하고 확인한다. {@link InstructionStartup} 과 같은 {@link InstructionPlan} 을 세우고 쓰지 않는다.
 *
 * <p>로그에는 지시문의 열쇠와 문장의 이름만 남긴다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
public class InstructionCheck {

    private final InstructionCatalog catalog;
    private final InstructionCopies copies;
    private final InstructionChanges changes;
    private final InstructionColumns columns;
    private final InstructionRepository instructions;
    private final PlatformTransactionManager manager;


    /**
     * 확인한다. 지시문을 읽을 칸이 아직 없으면 까닭을 남기고 통과한다. 새 서버가 마이그레이션으로 칸을 만들고 기동할 때 다시 확인한다.
     *
     * @throws IncompleteInstructionsException 이대로 배포하면 서버가 뜨지 않을 때
     */
    public void run() {
        List<String> missing = columns.missing();
        if (!missing.isEmpty()) {
            log.info("instructions check passed, not migrated yet missing={}", missing);
            return;
        }
        TransactionTemplate transaction = new TransactionTemplate(manager);
        transaction.setReadOnly(true);
        // 글과 이력을 나눠 읽는 사이에 관리자가 저장해도 한 때의 것을 본다
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_REPEATABLE_READ);
        transaction.executeWithoutResult(status -> check());
    }


    private void check() {
        List<StoredInstruction> stored = instructions.stored();
        InstructionPlan plan = InstructionPlan.of(catalog, stored, copies::read, changes.read(), instructions::savedByPerson);
        if (!plan.seeds()) {
            reportCopies(stored);
        }
        log.info("instructions check passed edition={} pending={}", plan.result().edition(), plan.steps());
    }


    /** 사본이 DB 와 다르면 알린다. 원본은 DB 라 확인의 결과를 바꾸지 않는다. */
    private void reportCopies(List<StoredInstruction> stored) {
        Map<String, StoredInstruction> rows = stored.stream().collect(Collectors.toMap(StoredInstruction::documentKey, Function.identity()));
        Map<InstructionId, InstructionDocument> read;
        try {
            read = copies.read();
        } catch (IllegalArgumentException | IllegalStateException ex) {
            log.warn("instruction copies are unreadable, ignored error={}", ex.getMessage());
            return;
        }
        List<InstructionId> different = read.entrySet().stream()
            .filter(copy -> !sameText(copy.getValue(), rows.get(copy.getKey().documentKey())))
            .map(Map.Entry::getKey)
            .toList();
        if (!different.isEmpty()) {
            log.warn("instruction copies differ from database, ignored instructions={}", different);
        }
    }


    /** 만든 재료는 사본을 넣을 때 빼므로 비교하지 않는다. */
    private static boolean sameText(InstructionDocument copy, StoredInstruction row) {
        if (row == null) {
            return false;
        }
        try {
            return InstructionDocument.parse(row.content()).seeded().equals(copy.seeded());
        } catch (IllegalArgumentException ex) {
            return false;
        }
    }
}
