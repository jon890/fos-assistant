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
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import lombok.AccessLevel;
import lombok.NoArgsConstructor;
import org.mockito.Mockito;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;

/** 지시문이 든 DB 를 검사마다 처음 상태로 되돌리고, DB 없이 조립하는 검사에 사본과 변경 파일로 만든 한 벌을 준다. */
@NoArgsConstructor(access = AccessLevel.PRIVATE)
public final class InstructionTestSupport {

    /**
     * DB 의 주소마다 첫 채우기 뒤의 줄이다. 줄 번호도 함께 봐 지웠다 다시 넣은 줄을 구분한다. 컨텍스트로 나누면 같은 MySQL DB 에 둘째 컨텍스트가
     * 붙을 때 줄을 새 번호로 다시 채워, 첫 컨텍스트가 떠 둔 줄과 달라진다.
     */
    private static final Map<String, List<String>> SEEDED = new HashMap<>();


    /** 앞 검사가 {@code memory} 를 비웠거나 지시문을 고쳤으면 지우고 다시 채운다. 지시문을 쓰지 않는 작은 컨텍스트에서는 아무것도 하지 않는다. */
    public static synchronized void restore(ApplicationContext context) {
        InstructionStartup startup = context.getBeanProvider(InstructionStartup.class).getIfAvailable();
        if (startup == null) {
            return;
        }
        JdbcTemplate jdbc = context.getBean(JdbcTemplate.class);
        String database = jdbc.execute((ConnectionCallback<String>)connection -> connection.getMetaData().getURL());
        if (!rows(jdbc).equals(SEEDED.get(database))) {
            clear(jdbc);
            startup.afterSingletonsInstantiated();
            SEEDED.put(database, rows(jdbc));
        }
        // 줄은 DatabaseCleanupListener 가 이미 되돌렸을 수 있다. 앞 검사가 고친 판을 읽어 둔 메모리 사본도 지금 판으로 맞춘다
        context.getBean(InstructionSets.class).current();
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


    private static List<String> rows(JdbcTemplate jdbc) {
        return jdbc.queryForList("SELECT CONCAT(id, ' ', document_key, ' ', revision) FROM memory WHERE collection = 'instructions' ORDER BY id", String.class);
    }
}
