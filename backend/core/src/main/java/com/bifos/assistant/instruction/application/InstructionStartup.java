package com.bifos.assistant.instruction.application;

import com.bifos.assistant.instruction.domain.IncompleteInstructionsException;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionEdition;
import com.bifos.assistant.instruction.domain.InstructionId;
import com.bifos.assistant.instruction.domain.InstructionPlan;
import com.bifos.assistant.instruction.domain.InstructionReason;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.instruction.infra.repository.InstructionRepository;
import com.bifos.assistant.memory.domain.entity.Memory;
import java.util.List;
import java.util.Optional;
import java.util.TreeMap;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * 서버가 요청을 받기 전에 지시문 한 벌을 준비하고 확인한다. 무엇을 쓸지는 {@link InstructionPlan} 이 정하고 여기서는 그대로 쓴다. 온전하지 않으면 예외로 시작을 멈춘다.
 *
 * <p>한 트랜잭션이라 일부만 들어가지 않는다. 다른 서버의 첫 채우기와 겹치면 한 번만 처음부터 다시 한다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
class InstructionStartup implements SmartInitializingSingleton {

    private final InstructionCatalog catalog;
    private final InstructionCopies copies;
    private final InstructionChanges changes;
    private final InstructionStore store;
    private final InstructionRepository instructions;
    private final InstructionSets sets;
    private final PlatformTransactionManager manager;


    @Override
    public void afterSingletonsInstantiated() {
        TransactionTemplate transaction = new TransactionTemplate(manager);
        // 아직 없는 줄을 잠그려 할 때 색인의 빈 자리까지 잠그지 않아, 그동안 기억을 넣을 수 있다
        transaction.setIsolationLevel(TransactionDefinition.ISOLATION_READ_COMMITTED);
        try {
            transaction.executeWithoutResult(status -> prepare());
        } catch (DataIntegrityViolationException | PessimisticLockingFailureException ex) {
            // 빈 DB 에 두 서버가 함께 처음 뜨면 한쪽의 채우기가 유일 제약이나 잠금에 밀린다. 이긴 쪽의 줄을 다시 읽어 잇는다
            log.warn("instructions prepared by another server, retrying once error={}", ex.getClass().getSimpleName());
            transaction.executeWithoutResult(status -> prepare());
        }
        log.info("instructions ready edition={}", sets.reload().edition());
    }


    private void prepare() {
        // 판 번호 문서를 먼저 잠가, 아직 도는 앞 서버의 저장과 겹치지 않게 한다. 지시문을 쓰는 모든 트랜잭션이 이 문서를 먼저 잠그므로 그 뒤에 읽은 줄은 바뀌지 않는다
        Optional<Memory> locked = store.lockEdition();
        InstructionPlan plan = InstructionPlan.of(catalog, instructions.stored(), copies::read, changes.read(), instructions::savedByPerson);
        Memory edition = plan.seeds() ? seed(plan) : locked.orElseThrow(() -> new IncompleteInstructionsException(List.of("판 번호 문서가 없다")));
        plan.steps().stream().filter(step -> step.action() != InstructionPlan.Action.SEED).forEach(step -> make(step, edition));

        InstructionSet.of(catalog, instructions.stored());
    }


    private Memory seed(InstructionPlan plan) {
        InstructionEdition edition = new InstructionEdition(new TreeMap<>());
        for (InstructionPlan.Step step : plan.steps()) {
            if (step.action() == InstructionPlan.Action.SEED) {
                edition = edition.with(step.id(), store.create(step.id(), step.title(), step.document()).revision());
            }
        }
        log.info("instructions seeded from copies count={}", edition.revisions().size());
        return store.createEdition(edition);
    }


    /** 변경 파일로 만든 글 하나를 쓰고 판 목록을 함께 고친다. */
    private void make(InstructionPlan.Step step, Memory edition) {
        InstructionId id = step.id();
        String reason = InstructionReason.change(id);
        Memory row;
        if (step.action() == InstructionPlan.Action.CREATE) {
            row = store.create(id, step.title(), step.document());
        } else {
            row = instructions.lockDocument(id.documentKey()).orElseThrow(() -> new IncompleteInstructionsException(List.of(id + " 의 글이 없다")));
            store.revise(row, step.document().render(), null, reason);
        }
        store.revise(edition, InstructionEdition.parse(edition.content()).with(id, row.revision()).render(), null, reason);
        log.info("instruction made from change file instruction={} revision={}", id, row.revision());
    }
}
