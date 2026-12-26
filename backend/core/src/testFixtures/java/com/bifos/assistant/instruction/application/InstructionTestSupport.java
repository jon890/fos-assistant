package com.bifos.assistant.instruction.application;

import com.bifos.assistant.instruction.domain.InstructionCatalog;
import com.bifos.assistant.instruction.domain.InstructionChange;
import com.bifos.assistant.instruction.domain.InstructionDeclaration;
import com.bifos.assistant.instruction.domain.InstructionDocument;
import com.bifos.assistant.instruction.domain.InstructionEdition;
import com.bifos.assistant.instruction.domain.InstructionId;
import com.bifos.assistant.instruction.domain.InstructionSet;
import com.bifos.assistant.instruction.domain.StoredInstruction;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.mockito.Mockito;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.JdbcTemplate;

/** 검사마다 지시문의 메모리 사본을 DB 에 맞추고, DB 없이 조립하는 검사에 사본과 변경 파일로 만든 한 벌을 준다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class InstructionTestSupport {

    /**
     * 앞 검사가 고친 판을 읽어 둔 메모리 사본을 지금 DB 의 판으로 맞춘다. 줄은 고치지 않는다. 줄은 {@code DatabaseCleanupListener} 만 되돌린다.
     *
     * <p>여기서도 줄을 채우면 같은 DB 를 쓰는 다른 컨텍스트가 뜬 기준 상태와 줄 번호가 달라진다. 지시문을 쓰지 않는 작은 컨텍스트에서는 아무것도 하지 않는다.
     */
    public static void refresh(ApplicationContext context) {
        context.getBeanProvider(InstructionSets.class).ifAvailable(InstructionSets::current);
    }


    /** 지시문의 줄과 이력을 모두 지운다. 지시문이 한 번도 없던 DB 와 같다. */
    public static void clear(JdbcTemplate jdbc) {
        jdbc.update("DELETE FROM memory_revision WHERE collection = 'instructions'");
        jdbc.update("DELETE FROM memory WHERE collection = 'instructions'");
    }


    /** 지금 코드의 선언과 저장소의 사본, 변경 파일로 만든 한 벌만 주는 대역이다. DB 를 읽지 않는다. */
    public static InstructionSets sets() {
        InstructionSets sets = Mockito.mock(InstructionSets.class);
        Mockito.when(sets.current()).thenReturn(fromRepository());
        return sets;
    }


    /** 저장소의 사본에 변경 파일을 적용한 한 벌이다. 선언과 맞지 않으면 예외가 나간다. */
    static InstructionSet fromRepository() {
        InstructionCatalog catalog = InstructionCatalog.current();
        Map<InstructionId, InstructionDocument> documents = new TreeMap<>(new InstructionCopies().read());
        new InstructionChanges().read().forEach((id, change) -> {
            InstructionDocument previous = change.creates() ? null : documents.get(id.withContract(id.contract() - 1));
            documents.putIfAbsent(id, made(change, previous));
        });
        InstructionEdition edition = new InstructionEdition(new TreeMap<>());
        List<StoredInstruction> rows = new ArrayList<>();
        for (InstructionDeclaration declaration : catalog.declarations()) {
            InstructionDocument document = documents.get(declaration.id());
            if (document != null) {
                rows.add(new StoredInstruction(declaration.id().documentKey(), 1, document.render()));
                edition = edition.with(declaration.id(), 1);
            }
        }
        rows.add(new StoredInstruction(InstructionId.EDITION_DOCUMENT, 1, edition.render()));
        return InstructionSet.of(catalog, rows);
    }


    private static InstructionDocument made(InstructionChange change, InstructionDocument previous) {
        return change.creates() ? change.created() : change.apply(previous, 1);
    }
}
