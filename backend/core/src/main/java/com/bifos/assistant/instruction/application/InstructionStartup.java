package com.bifos.assistant.instruction.application;

import com.bifos.assistant.instruction.domain.IncompleteInstructionsException;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionChange;
import com.bifos.assistant.instruction.domain.InstructionDeclaration;
import com.bifos.assistant.instruction.domain.InstructionDocument;
import com.bifos.assistant.instruction.domain.InstructionEdition;
import com.bifos.assistant.instruction.domain.InstructionId;
import com.bifos.assistant.instruction.domain.InstructionReason;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.instruction.infra.repository.InstructionRepository;
import com.bifos.assistant.memory.domain.entity.Memory;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.SortedMap;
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
 * 서버가 요청을 받기 전에 지시문 한 벌을 준비하고 확인한다. 온전하지 않으면 예외로 시작을 멈춘다.
 *
 * <ol>
 * <li>지시문이 한 줄도 없는 DB 면 사본을 모두 넣는다. 줄이 하나라도 있으면 사본을 읽지 않는다.</li>
 * <li>선언의 모양 번호의 글이 없으면 앞 번호의 지금 글에 변경 파일을 적용해 만든다. 앞 이미지로 되돌린 동안 앞 글만 고쳐졌으면 다시 만든다. 옛 번호의 줄은 지우지 않는다.</li>
 * <li>모든 선언에 맞는 글이 있는지 본다.</li>
 * </ol>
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
        // 판 번호 문서를 먼저 잠가, 아직 도는 앞 서버의 저장과 겹치지 않게 한다
        Optional<Memory> locked = store.lockEdition();
        if (locked.isEmpty() && !instructions.stored().isEmpty()) {
            throw new IncompleteInstructionsException(List.of("판 번호 문서가 없다"));
        }
        Memory edition = locked.orElseGet(this::seed);
        Map<InstructionId, InstructionChange> pending = changes.read();
        catalog.declarations().forEach(declaration -> advance(declaration, edition, pending));

        InstructionSet.of(catalog, instructions.stored());
    }


    private Memory seed() {
        InstructionEdition edition = new InstructionEdition(new TreeMap<>());
        for (Map.Entry<InstructionId, InstructionDocument> copy : copies.read().entrySet()) {
            store.create(copy.getKey(), titleOf(copy.getKey()), copy.getValue().seeded());
            edition = edition.with(copy.getKey(), 1);
        }
        log.info("instructions seeded from copies count={}", edition.revisions().size());
        return store.createEdition(edition);
    }


    /** 선언의 모양 번호까지 변경 파일을 차례로 적용한다. 만든 재료가 그대로인 글은 두고, 옛 번호의 글은 고치지 않는다. */
    private void advance(InstructionDeclaration declaration, Memory edition, Map<InstructionId, InstructionChange> pending) {
        InstructionId wanted = declaration.id();
        SortedMap<Integer, Memory> rows = rowsOf(wanted);
        for (int contract = rows.isEmpty() ? 1 : rows.firstKey(); contract <= wanted.contract(); contract++) {
            InstructionId id = wanted.withContract(contract);
            Memory row = rows.get(contract);
            Memory previous = rows.get(contract - 1);
            InstructionChange change = pending.get(id);
            if (row != null && upToDate(id, row, previous, change)) {
                continue;
            }
            InstructionDocument document = made(id, change, previous, row == null ? "" : revertHint(id));
            if (row == null) {
                row = store.create(id, declaration.title(), document);
                rows.put(contract, row);
            } else {
                store.revise(row, document.render(), null, InstructionReason.change(id));
            }
            store.revise(edition, InstructionEdition.parse(edition.content()).with(id, row.revision()).render(), null, InstructionReason.change(id));
            log.info("instruction made from change file instruction={} revision={}", id, row.revision());
        }
    }


    /**
     * 이미 있는 글이 앞 번호의 지금 글에서 만든 것인지 본다. 앞 이미지로 되돌린 동안 앞 글이 고쳐졌으면 거짓이고, 부르는 쪽이 다시 만든다.
     *
     * @throws IncompleteInstructionsException 적용한 변경 파일이 달라졌거나, 앞 글과 이 글을 사람이 모두 고쳐 서버가 합칠 수 없을 때
     */
    private boolean upToDate(InstructionId id, Memory row, Memory previous, InstructionChange change) {
        InstructionDocument.Made made = parse(id, row).made();
        if (made == null) {
            return true;
        }
        if (change != null && !change.hash().equals(made.changeHash())) {
            throw new IncompleteInstructionsException(List.of(id + " 에 이미 적용한 변경 파일이 달라졌다. 고치지 말고 모양 번호를 올린다"));
        }
        if (previous == null || made.fromHash() == null) {
            return true;
        }
        InstructionId from = id.withContract(id.contract() - 1);
        if (parse(from, previous).bodyHash().equals(made.fromHash())) {
            return true;
        }
        if (store.savedByPerson(row)) {
            throw new IncompleteInstructionsException(
                List.of(id + " 를 만든 뒤 " + from + " 과 " + id + " 을 사람이 모두 고쳤다. " + from + " 을 앞 버전으로 되돌리면 뜬다"));
        }
        return false;
    }


    /** 그 지시문의 모양 번호마다의 줄이다. */
    private SortedMap<Integer, Memory> rowsOf(InstructionId wanted) {
        SortedMap<Integer, Memory> rows = new TreeMap<>();
        for (int contract = 1; contract <= wanted.contract(); contract++) {
            Optional<Memory> row = instructions.lockDocument(wanted.withContract(contract).documentKey());
            if (row.isPresent()) {
                rows.put(contract, row.get());
            }
        }
        return rows;
    }


    private static InstructionDocument made(InstructionId id, InstructionChange change, Memory previous, String hint) {
        if (change == null) {
            throw new IncompleteInstructionsException(List.of(id + (previous == null ? " 의 글도 변경 파일도 없다" : " 를 만들 변경 파일이 없다") + hint));
        }
        if (change.creates() != (previous == null)) {
            throw new IncompleteInstructionsException(List.of(id + (previous == null
                ? " 의 앞 글이 없는데 변경 파일이 새 지시문이 아니다"
                : " 의 앞 글이 있는데 변경 파일이 새 지시문이다")));
        }
        if (previous == null) {
            return change.created();
        }
        try {
            return change.apply(parse(id.withContract(id.contract() - 1), previous), previous.revision());
        } catch (IllegalArgumentException ex) {
            throw new IncompleteInstructionsException(List.of(id + " " + ex.getMessage() + hint));
        }
    }


    /** 이미 만든 글을 다시 만들지 못할 때 덧붙인다. 적용한 변경 파일은 고칠 수 없으므로 앞 글을 되돌리라고 알린다. */
    private static String revertHint(InstructionId id) {
        InstructionId from = id.withContract(id.contract() - 1);
        return ". 변경 파일을 고치지 말고 " + from + " 을 앞 버전으로 되돌린 뒤 그 고침을 " + id + " 에 저장한다";
    }


    private String titleOf(InstructionId id) {
        return catalog.declarations().stream()
            .filter(declaration -> declaration.id().key().equals(id.key()))
            .map(InstructionDeclaration::title)
            .findFirst()
            .orElseThrow(() -> new IncompleteInstructionsException(List.of(id + " 의 선언이 없는데 사본이 있다")));
    }


    private static InstructionDocument parse(InstructionId id, Memory row) {
        try {
            return InstructionDocument.parse(row.content());
        } catch (IllegalArgumentException ex) {
            throw new IncompleteInstructionsException(List.of(id + " " + ex.getMessage()));
        }
    }
}
