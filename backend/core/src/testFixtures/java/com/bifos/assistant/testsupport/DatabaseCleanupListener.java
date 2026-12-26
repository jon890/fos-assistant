package com.bifos.assistant.testsupport;

import com.bifos.assistant.instruction.application.InstructionTestSupport;
import java.sql.SQLException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import javax.sql.DataSource;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.TestContext;
import org.springframework.test.context.support.AbstractTestExecutionListener;

/**
 * 검사가 끝날 때마다 DB 를 컨텍스트가 뜬 직후로 되돌린다. {@link BackendIntegrationTest} 가 건다.
 *
 * <p>Flyway 와 기동이 넣은 줄은 남고, 검사가 더하거나 고치거나 지운 줄은 되돌아간다. 검사는 줄을 직접 지우지 않는다.
 * {@link ExtraTestDatabase} 로 둔 DB 도 함께 되돌린다.
 *
 * <p>Spring 은 {@code afterTestMethod} 를 순서 값이 큰 리스너부터 부른다. {@link #ORDER} 가 트랜잭션 리스너(4000)보다 작아 되돌리기가
 * 끝난 뒤에 돈다. {@link IntegrationTestIsolation} 의 join 은 Spring 확장보다 먼저 돌므로, 요청 밖 작업이 늦게 쓴 줄도 함께 지운다.
 */
public class DatabaseCleanupListener extends AbstractTestExecutionListener {

    static final int ORDER = 3500;

    private static final Duration IDLE_LIMIT = Duration.ofSeconds(30);

    /** 컨텍스트마다 뜬 직후의 줄이다. 닫힌 컨텍스트를 붙잡지 않는다. */
    private static final Map<ApplicationContext, Map<DataSource, DatabaseBaseline>> BASELINES = new WeakHashMap<>();


    @Override
    public int getOrder() {
        return ORDER;
    }


    /** 그 컨텍스트의 첫 검사가 줄을 쓰기 전에 기준 상태를 뜬다. */
    @Override
    public void prepareTestInstance(TestContext testContext) throws SQLException, InterruptedException {
        ApplicationContext context = testContext.getApplicationContext();
        synchronized (BASELINES) {
            if (!BASELINES.containsKey(context)) {
                context.getBean(TrackingBackgroundTasks.class).awaitIdle(IDLE_LIMIT);
                // 지시문 도우미가 처음 부를 때 지시문을 다시 채운다. 먼저 불러 그 줄을 기준 상태로 삼는다
                InstructionTestSupport.restore(context);
                BASELINES.put(context, capture(context));
            }
        }
    }


    @Override
    public void afterTestMethod(TestContext testContext) throws SQLException {
        ApplicationContext context = testContext.getApplicationContext();
        Map<DataSource, DatabaseBaseline> baselines;
        synchronized (BASELINES) {
            baselines = BASELINES.get(context);
        }
        for (Map.Entry<DataSource, DatabaseBaseline> entry : baselines.entrySet()) {
            entry.getValue().restore(entry.getKey());
        }
    }


    private static Map<DataSource, DatabaseBaseline> capture(ApplicationContext context) throws SQLException {
        List<DataSource> sources = new ArrayList<>(List.of(context.getBean(DataSource.class)));
        context.getBeanProvider(ExtraTestDatabase.class).forEach(extra -> extra.dataSource().ifPresent(sources::add));
        Map<DataSource, DatabaseBaseline> baselines = new LinkedHashMap<>();
        for (DataSource source : sources) {
            baselines.put(source, DatabaseBaseline.capture(source));
        }
        return baselines;
    }
}
