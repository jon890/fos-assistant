package com.bifos.assistant.instruction.application;

import com.bifos.assistant.instruction.domain.IncompleteInstructionsException;
import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionId;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.instruction.infra.repository.InstructionRepository;
import java.util.List;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * 지금 판의 지시문 한 벌을 준다(ADR-20261226 / instructions-in-db).
 *
 * <p>확인한 한 벌을 메모리에 두고, 부를 때마다 판 번호 한 줄만 읽어 바뀌었을 때만 모두 다시 읽는다. 그래서 저장한 글은 다음에 시작하는 실행부터 쓰인다.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class InstructionSets {

    private final InstructionCatalog catalog;
    private final InstructionRepository instructions;

    /** 마지막으로 확인한 한 벌이다. 서버가 요청을 받기 전에 {@link InstructionStartup} 이 채운다. */
    private volatile InstructionSet verified;


    /**
     * 새로 시작하는 실행이 쓸 한 벌이다. 실행 하나는 이 값 하나로 끝까지 글을 만든다.
     *
     * <p>새 판이 온전하지 않으면 바꿔 끼우지 않고 마지막으로 확인한 한 벌을 준다. DB 를 읽지 못하면 예외가 그대로 나가 실행을 시작하지 않는다.
     *
     * @throws IncompleteInstructionsException 확인한 한 벌이 한 번도 없었고 지금 판도 온전하지 않을 때
     */
    public InstructionSet current() {
        InstructionSet known = verified;
        if (known != null && instructions.edition().filter(edition -> edition == known.edition()).isPresent()) {
            return known;
        }
        try {
            return reload();
        } catch (IncompleteInstructionsException ex) {
            if (known == null) {
                throw ex;
            }
            log.error("instruction edition is incomplete, keeping edition={} problems={}", known.edition(), ex.getMessage());
            return known;
        }
    }


    /** 메모리에 둔 글의 수다. */
    public int size() {
        InstructionSet known = verified;
        return known == null ? 0 : known.size();
    }


    /** 판 번호와 상관없이 지금 글을 모두 읽고 확인해 바꿔 끼운다. 온전하지 않으면 바꾸지 않고 예외를 던진다. */
    public InstructionSet reload() {
        List<String> keys = Stream.concat(
            Stream.of(InstructionId.EDITION_DOCUMENT),
            catalog.declarations().stream().map(declaration -> declaration.id().documentKey())).toList();
        InstructionSet loaded = InstructionSet.of(catalog, instructions.storedWithKeys(keys));
        verified = loaded;
        return loaded;
    }
}
