// 코드 규칙: rule-43. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import org.gradle.api.artifacts.component.ModuleComponentIdentifier
import org.gradle.api.plugins.JavaPluginExtension
import org.gradle.api.plugins.quality.Checkstyle
import org.gradle.api.plugins.quality.CheckstyleExtension
import org.gradle.api.tasks.SourceSetContainer
import org.gradle.api.tasks.Sync
import org.gradle.api.tasks.bundling.Jar
import org.gradle.api.tasks.testing.Test
import org.gradle.language.jvm.tasks.ProcessResources
import org.openapitools.generator.gradle.plugin.tasks.GenerateTask

// Spring Boot Gradle 플러그인이 끌어오는 httpclient5, httpcore5, commons-lang3, Jackson 3 과
// OpenAPI Generator 플러그인이 끌어오는 guava, handlebars, Jackson 2 를 보안 패치 버전 이상으로 올린다.
// 빌드 스크립트 classpath 에만 걸리고 애플리케이션 런타임에는 영향이 없다.
buildscript {
    dependencies {
        constraints {
            classpath(libs.httpclient5)
            classpath(libs.httpcore5)
            classpath(libs.httpcore5.h2)
            classpath(libs.commons.lang3)
            classpath(libs.guava)
            classpath(libs.handlebars)
            classpath(libs.jackson3.core)
            classpath(libs.jackson3.databind)
            classpath(libs.jackson2.core)
            classpath(libs.jackson2.databind)
        }
    }
}

plugins {
    alias(libs.plugins.spring.boot) apply false
    alias(libs.plugins.spring.dependency.management) apply false
    alias(libs.plugins.spotless) apply false
    alias(libs.plugins.openrewrite) apply false
    alias(libs.plugins.openapi.generator) apply false
}

group = "com.bifos"
version = "0.1.0-SNAPSHOT"

/**
 * rewriteChanged 가 rewriteRun 직전에 저장소 밖에 떠 둔 파일과 범위다.
 * files 는 backend 아래 git 이 무시하지 않는 모든 파일이고, inScope 는 그 가운데 결과를 남길 Java 파일이다.
 */
class RewriteSnapshot(val dir: Path, val files: List<String>, val inScope: Set<String>)

var rewriteSnapshot: RewriteSnapshot? = null

fun gitLines(vararg args: String): List<String> {
    val result = providers.exec {
        workingDir = rootProject.projectDir
        commandLine("git", "-c", "core.quotePath=false", *args)
        isIgnoreExitValue = true
    }
    if (result.result.get().exitValue != 0) {
        throw GradleException(
            "git ${args.joinToString(" ")} 이 실패했다. `git fetch origin` 뒤에 다시 돌린다.\n" +
                result.standardError.asText.get()
        )
    }
    return result.standardOutput.asText.get().lines().filter { it.isNotBlank() }
}

/** rewriteChanged 가 이 순서로 모듈을 돌린다. settings.gradle.kts 의 모듈을 모두 적는다. */
val rewriteTaskPaths = listOf(":shared", ":user", ":core", ":quality", ":admin", ":app").map { "$it:rewriteRun" }

val rewriteChangedPrepare = tasks.register("rewriteChangedPrepare") {
    description = "rewriteChanged 가 레시피 실행 전 파일을 떠 둔다."
    doLast {
        if (!gradle.taskGraph.hasTask(":rewriteChanged")) {
            return@doLast
        }
        val base = gitLines("merge-base", "HEAD", "origin/main").single()
        val changed = gitLines("diff", "--name-only", "--relative", base) +
            gitLines("ls-files", "--others", "--exclude-standard")
        val inScope = changed.filter { it.endsWith(".java") && rootProject.file(it).isFile }.toSortedSet()
        if (inScope.isEmpty()) {
            logger.lifecycle("rewriteChanged: 공통 조상 뒤에 바뀐 Java 파일이 없어 레시피를 돌리지 않는다.")
            return@doLast
        }
        val files = gitLines("ls-files", "--cached", "--others", "--exclude-standard").filter { rootProject.file(it).isFile }
        val dir = Files.createTempDirectory("rewrite-changed-")
        files.forEach { name ->
            val saved = dir.resolve(name)
            Files.createDirectories(saved.parent)
            Files.copy(rootProject.file(name).toPath(), saved)
        }
        rewriteSnapshot = RewriteSnapshot(dir, files, inScope)
        logger.lifecycle("rewriteChanged: 범위 안 Java 파일 ${inScope.size}개. 실행 전 파일을 $dir 에 떠 두었다.")
    }
}

/**
 * rewriteRun 이 끝나면 범위 밖 파일을 실행 전 내용으로 되돌린다.
 * rewriteRun 이 실패했으면 범위 안 파일까지 모두 실행 전 내용으로 되돌린다.
 * 모든 모듈의 rewriteRun 이 끝나기 전에는 스냅샷을 지우지 않는다.
 */
val rewriteChangedRestore = tasks.register("rewriteChangedRestore") {
    description = "rewriteChanged 가 범위 밖 파일을 실행 전 내용으로 되돌린다."
    onlyIf("rewriteChanged 가 실행 전 파일을 떠 두었다") { rewriteSnapshot != null }
    doLast {
        val snapshot = rewriteSnapshot ?: return@doLast
        val rewriteTasks = rewriteTaskPaths.map { tasks.getByPath(it) }
        val allDone = rewriteTasks.all { it.state.executed }
        val failed = rewriteTasks.any { it.state.failure != null }
        val targets = if (allDone && failed) snapshot.files else snapshot.files.filterNot { it in snapshot.inScope }
        val restored = mutableListOf<String>()
        try {
            targets.forEach { name ->
                val saved = snapshot.dir.resolve(name)
                val current = rootProject.file(name).toPath()
                if (!Files.isRegularFile(current) || Files.mismatch(saved, current) != -1L) {
                    Files.createDirectories(current.parent)
                    Files.copy(saved, current, StandardCopyOption.REPLACE_EXISTING)
                    restored += name
                }
            }
        } catch (e: Exception) {
            throw GradleException("rewriteChanged: 파일을 되돌리지 못했다. 실행 전 내용이 ${snapshot.dir} 에 남아 있다.", e)
        }
        if (!allDone) {
            return@doLast
        }
        val fixed = if (failed) {
            emptyList()
        } else {
            snapshot.inScope.filter { Files.mismatch(snapshot.dir.resolve(it), rootProject.file(it).toPath()) != -1L }
        }
        snapshot.dir.toFile().deleteRecursively()
        rewriteSnapshot = null
        if (failed) {
            logger.error("rewriteChanged: rewriteRun 이 실패해 파일 ${restored.size}개를 실행 전 내용으로 되돌렸다.")
            return@doLast
        }
        logger.lifecycle("rewriteChanged: 범위 밖 파일 ${restored.size}개를 실행 전 내용으로 되돌렸다.")
        logger.lifecycle("rewriteChanged: 범위 안에서 고친 파일 ${fixed.size}개.")
        fixed.forEach { logger.lifecycle("  $it") }
    }
}

/** :shared:bundleContract 가 계약을 풀어 쓰는 파일이다(shared 의 build 디렉터리 기준). */
val CONTRACT_BUNDLE = "contract-bundle/control-plane.json"

fun Project.exportTestClasses() {
    val exported = configurations.create("exportedTestClasses") {
        isCanBeConsumed = true
        isCanBeResolved = false
        description = "ArchUnit 이 다른 모듈의 테스트 클래스를 읽도록 클래스 디렉터리를 낸다."
    }
    artifacts.add(exported.name, layout.buildDirectory.dir("classes/java/test")) {
        builtBy(tasks.named("testClasses"))
    }
}

val catalog = libs

/**
 * 금융 플러그인 왕복 테스트(FinancialConnectorTestBase)는 connectors/tossinvest 의 의존성 폴더를 읽는다.
 * 워크트리는 원래 저장소의 의존성 폴더를 링크하지 않으므로, 새 워크트리에서는 그 폴더가 없어 테스트가 setup 에서 실패한다.
 * 폴더가 없을 때만 lockfile 로 설치한다. 이미 있으면(CI 의 backend job 이 먼저 설치한다) 건너뛴다.
 */
val tossinvestTestDependencies = tasks.register<Exec>("tossinvestTestDependencies") {
    description = "금융 플러그인 왕복 테스트가 읽는 tossinvest 의존성이 없으면 lockfile 로 설치한다."
    val connector = file("../connectors/tossinvest")
    onlyIf("tossinvest 의존성 폴더가 없다") { !connector.resolve("node_modules").isDirectory }
    commandLine("bun", "install", "--frozen-lockfile", "--cwd", connector.path)
}

subprojects {
    apply(plugin = "java")
    apply(plugin = "checkstyle")
    apply(plugin = "io.spring.dependency-management")
    apply(plugin = "com.diffplug.spotless")
    apply(plugin = "org.openrewrite.rewrite")

    group = "com.bifos"
    version = "0.1.0-SNAPSHOT"

    // 로컬 JDK 가 25 보다 새로워도 Java 25 API 로만 컴파일한다.
    // sourceCompatibility 만으로는 26 이상에만 있는 API 가 로컬에서 통과하고 CI(JDK 25)에서만 깨진다.
    configure<JavaPluginExtension> {
        sourceCompatibility = JavaVersion.VERSION_25
    }
    tasks.withType<JavaCompile>().configureEach {
        options.release = 25
        // Spring 이 인자 이름을 반사로 읽는다. boot 플러그인은 app 에만 있으므로 여기서 켠다.
        options.compilerArgs.add("-parameters")
    }

    repositories {
        mavenCentral()
    }

    configurations.named("compileOnly") {
        extendsFrom(configurations.named("annotationProcessor").get())
    }

    // BOM 의 버전을 프로젝트 속성으로 덮는다. imports 안의 bomProperty 로 주면 app 모듈에 옛 버전이 그대로 남았다
    // (2026-12-22 dependencyInsight 로 확인).
    extra["jackson-bom.version"] = catalog.versions.jackson3.get()
    extra["jackson-2-bom.version"] = catalog.versions.jackson2.get()

    configure<io.spring.gradle.dependencymanagement.dsl.DependencyManagementExtension> {
        imports {
            mavenBom("org.springframework.boot:spring-boot-dependencies:${catalog.versions.spring.boot.get()}")
        }
    }

    dependencies {
        add("implementation", catalog.bundles.spring.boot.starters)

        add("runtimeOnly", catalog.mysql.connector.j)
        add("implementation", catalog.flyway.mysql)
        add("runtimeOnly", catalog.micrometer.registry.prometheus)

        add("implementation", catalog.jjwt.api)
        add("runtimeOnly", catalog.bundles.jwt)

        add("implementation", catalog.commons.compress)

        // 로그인 사이트의 등록 도메인을 공개 접미사 목록으로 정한다(docs/features/browser/in-chat-login/design.md 의 DECISION15).
        add("implementation", catalog.guava)

        add("compileOnly", catalog.lombok)
        add("annotationProcessor", catalog.lombok)
        add("testCompileOnly", catalog.lombok)
        add("testAnnotationProcessor", catalog.lombok)

        add("testImplementation", catalog.bundles.spring.test)
        add("testRuntimeOnly", catalog.junit.platform.launcher)
        add("testRuntimeOnly", catalog.h2.database)

        add("rewrite", platform(catalog.openrewrite.recipe.bom))
        add("rewrite", catalog.openrewrite.static.analysis)
        add("rewrite", catalog.openrewrite.migrate.java)

        // Checkstyle 과 OpenRewrite 가 끌어오는 guava 를 보안 패치 버전 이상으로 올린다.
        constraints {
            add("checkstyle", catalog.guava)
            add("rewrite", catalog.guava)
        }
    }

    // 버전 원본을 테스트 classpath에 싣는다. Java에 별도 버전 상수를 두지 않는다.
    // 서브프로젝트에서 ../hermes 는 backend 의 형제가 아니다.
    tasks.named<ProcessResources>("processTestResources") {
        from(rootProject.file("../hermes/tests/hermes_contract.py")) {
            into("hermes")
        }
    }

    /**
     * 테스트 JVM 을 둘로 나눠 돌린다. 하나로 직렬 실행하면 4 vCPU 의 CI runner 에서 CPU 대부분이 논다.
     * JVM 마다 Spring 컨텍스트가 따로 뜨고(JVM 당 약 15초) H2 메모리 DB 도 따로 있다.
     * JVM 이 함께 쓰는 것은 파일 시스템뿐이므로, 테스트가 쓰는 디렉터리는 Gradle 이 JVM 마다 주는
     * org.gradle.test.worker 번호를 이름에 넣어 나눈다(application-test.yml 의 build/test-* 가 그렇다).
     * 새 테스트가 고정된 경로나 포트를 쓰면 JVM 사이에 부딪히므로 번호가 든 경로나 임시 디렉터리, 0번 포트를 쓴다.
     * 근거는 backend/docs/adr/ADR-20261007-test-context-base.md 의 「테스트 JVM 을 나눈다」 절이 갖는다.
     */
    val testForks = 2
    // CI 가 app 테스트를 runner 여러 대에 나눌 때의 묶음이다(-PtestShard=<이름>). 항목은 패키지이고, `*` 로 끝나면 클래스 이름의 앞부분이다.
    // 한 클래스가 여러 묶음에 걸리면 가장 긴 항목의 묶음에 든다. 새 패키지는 rest 에 든다. 한 묶음이 크게 길어지면 여기를 고친다.
    // 따로 두었던 admin 과 mcp 는 JUnit 합이 141초로 rest 의 절반이 안 되는데도 테스트 구간이 150초였다(2026-12-27 CI, JVM 2개). 묶음마다 문맥을 띄우는 데 드는 시간이 커서다. 그래서 다른 묶음에 합친다.
    // mcp 를 connector 에 모두 두면 그 테스트 구간이 432초가 됐다. runner 마다 빠르기가 달라 묶음의 균형은 벽시계가 아니라 JUnit 합으로 맞춘다.
    // mcp 는 합이 가장 작던 chat 에 두고, 혼자 43초인 McpBrowserTabToolsTest 만 connector 에 둔다.
    // connector 의 금융 왕복 테스트 셋(JUnit 합 약 78초)은 chat 묶음으로 옮겨 균형을 맞춘다.
    val testShardPackages = mapOf(
        "connector" to listOf("connector", "mcp/McpBrowserTabToolsTest*"),
        "chat" to listOf(
            "chat",
            "mcp",
            "architecture",
            "connector/ConnectorGuardBindingRoundTripTest*",
            "connector/approval/application/FinancialConditionalProducerRoundTripTest*",
            "connector/approval/application/FinancialConnectorProducerRoundTripTest*",
        ),
    )
    val sourceSets = extensions.getByType(SourceSetContainer::class.java)

    tasks.named<Test>("test") {
        dependsOn(tossinvestTestDependencies)
        maxParallelForks = testForks
        // mysql 태그는 실제 MySQL 서버가 있어야 돈다. 마이그레이션 검사와 저장소 쿼리 검사가 그 태그이고 mysqlMigrationTest 가 따로 돌린다.
        // model-eval 태그는 실제 모델을 부르는 답 판정이고 memoryJudgeEval 이 따로 돌린다.
        // embedding-eval 태그는 실제 임베딩 서비스를 부르는 회수 측정이고 memoryEmbeddingEval 이 따로 돌린다.
        // link-race 태그는 스레드로 링크를 바꿔치기하는 #359 재현이고 linkRaceTest 가 따로 돌린다.
        useJUnitPlatform {
            excludeTags("mysql", "model-eval", "embedding-eval", "link-race")
        }
        // 전체 검사가 함께 보존하는 Spring 문맥은 기본 512MB 힙에 들어가지 않는다.
        // 가장 많이 쓰는 때는 ArchitectureRulesTest 가 운영과 테스트 클래스 그래프를 읽어 쥔 동안이고, 그 클래스가 끝나면 그래프를 놓는다.
        // 2026-12-26 측정: 묶음을 나누지 않은 :app:test 에서 그동안 Full GC 뒤에도 최대 1026MB 가 살아 있었다. Spring 문맥 등이 약 250MB, 그래프가 나머지다.
        // 1g 는 한도에 닿고 1280m 는 80% 를 넘어 1536m 로 둔다. 낮추려면 그래프를 읽는 동안의 힙부터 줄이고 다시 잰다.
        maxHeapSize = "1536m"
        // Spring 이 띄운 검사 컨텍스트를 몇 개까지 메모리에 남겨 둘지다. 넘으면 가장 오래 쓰지 않은 것을 닫는다.
        // 2026-10-07 측정: 전체 검사가 띄우는 컨텍스트는 1개이고(HikariPool-N 의 최댓값이 1, Full GC 0번) 3번 연속 같았다.
        // 측정한 수보다 큰 가장 작은 값인 2 로 두어, 컨텍스트가 하나 늘어도 닫혀 다시 뜨지 않게 한다.
        // 컨텍스트가 늘면 HikariPool-N 의 최댓값과 Pause Full 수를 다시 보고 이 값을 올린다.
        systemProperty("spring.test.context.cache.maxSize", "2")
    }

    /**
     * ArchUnit 기준 파일을 쓰는 설정은 Gradle 속성으로만 켠다.
     * 같은 이름의 JVM 시스템 속성으로 넘기면 ArchUnit 이 archunit.properties 값 대신 쓴다.
     * 갱신 방법은 backend/docs/code-architecture.md 의 「구조 규칙의 기준 파일」 절에 있다.
     * 기준 파일 입력은 app 의 테스트만 건다. 폴더는 backend/app/config/archunit 에 있다.
     */
    val archunitFreezeProperties = listOf(
        "archunit.freeze.refreeze",
        "archunit.freeze.store.default.allowStoreCreation",
        "archunit.freeze.store.default.allowStoreUpdate",
    )

    tasks.withType<Test>().configureEach {
        // 상대 경로(../test, ../connectors, ../hermes)는 단일 프로젝트 때처럼 backend 기준이다.
        // 모듈이 나란히 돌면 worker 번호가 다시 1부터라, 파일 디렉터리는 프로젝트 이름으로 나눈다.
        workingDir = rootProject.projectDir
        systemProperty("fos.test.project", project.name)
        // 그림을 다루는 테스트가 AWT 를 올리면 맥은 테스트 JVM 을 앱으로 보고 Dock 에 띄우며 쓰던 창의 포커스를 뺏는다. 화면 없이 띄운다.
        systemProperty("java.awt.headless", "true")
        // 테스트 JVM 은 C1 컴파일러만 쓴다. 기동 동안 클래스 약 3만 개를 올리며 JIT 가 벽시계 27초에 CPU 41초를 썼고(2026-12-14 JFR),
        // 4 vCPU runner 에서 JVM 두 개의 C2 컴파일이 테스트와 CPU 를 다퉜다. 테스트 코드는 짧게 돌아 C2 의 최적화를 거의 쓰지 못한다.
        jvmArgs("-XX:TieredStopAtLevel=1")
        // --tests 필터는 모듈마다 적용된다. 한 모듈에만 있는 테스트를 루트에서 고르면 나머지 모듈은 대상이 없다.
        filter.isFailOnNoMatchingTests = false
        archunitFreezeProperties.forEach { name ->
            providers.gradleProperty(name).orNull?.let { systemProperty(name, it) }
        }
        // 검사 메서드의 순서를 바꿔 앞 검사가 남긴 상태를 찾을 때 준다. 예: -Pjunit.jupiter.testmethod.order.default=com.bifos.assistant.testsupport.ReversedMethodNameOrder
        providers.gradleProperty("junit.jupiter.testmethod.order.default").orNull?.let { systemProperty("junit.jupiter.testmethod.order.default", it) }
        // 기억 합성 측정의 기준 파일을 다시 쓰는 속성이다. 절차는 docs/features/memory/memory/flow.md 의 「기준 파일」 이 갖는다.
        providers.gradleProperty("memoryEval.writeBaseline").orNull?.let { systemProperty("memoryEval.writeBaseline", it) }
        // 테스트가 backend 밖의 파일(hermes/, test/, connectors/ 의 원본)을 입력으로 선언하지 않고 읽는다.
        // 빌드 캐시에서 결과를 가져오면 그 파일만 바뀐 PR 이 테스트를 돌리지 않고 통과하므로 테스트는 캐시하지 않는다.
        outputs.doNotCacheIf("backend 밖의 파일을 선언하지 않고 읽는다") { true }
        // 계약 검사는 :shared:bundleContract 가 미리 풀어 둔 계약을 읽는다(ContractFiles.load). JVM 마다 다시 풀지 않게 한다.
        val contractBundle = rootProject.project(":shared").layout.buildDirectory.file(CONTRACT_BUNDLE)
        dependsOn(":shared:bundleContract")
        inputs.file(contractBundle).withPropertyName("contractBundle").withPathSensitivity(PathSensitivity.NONE)
        systemProperty("fos.contract.bundle", contractBundle.get().asFile.absolutePath)
        // -PtestShard=<k>/<n> 이면 테스트 클래스를 n 묶음으로 나눠 k 번째만 돈다. CI 가 runner 여러 대에 나눠 돌릴 때 쓴다.
        // 테스트가 CPU 를 다 써서 한 runner 안에서 JVM 을 늘려도 빨라지지 않았다(2026-12-14, JVM 4개에서 클래스 시간 합이 두 배).
        // 묶음은 바깥 클래스 이름의 hash 로 정한다. 중첩 클래스는 바깥 클래스와 같은 묶음에 든다.
        // -PtestShard=<이름> 이면 testShardPackages 의 패키지 묶음만 돌고, rest 는 어느 묶음에도 들지 않은 나머지를 돈다.
        // hash 로 나누면 무거운 클래스가 한 묶음에 몰렸고 구조 규칙 테스트가 묶음마다 운영 클래스 전체를 다시 읽었다.
        // 이름 묶음은 app 과 admin 만 나눈다. CI 에서 shared, user, core, quality 는 한 job 에서 통째로 돈다.
        // 그래서 로컬에서 루트에 -PtestShard=<이름> 을 주면(./gradlew test -PtestShard=chat) 그 네 모듈의 테스트는 거르지 않고 모두 돈다. app 묶음만 보려면 :app:test :admin:test 에 준다.
        providers.gradleProperty("testShard").orNull?.takeIf { '/' in it || project.name in listOf("app", "admin") }?.let { shard ->
            val inShard = testShardFilter(shard, testShardPackages)
            exclude { element ->
                !element.isDirectory &&
                    element.name.endsWith(".class") &&
                    !inShard(element.path.substringBefore('$').removeSuffix(".class"))
            }
        }
    }

    /**
     * CI 의 서버 job 이 쓰는 라이브러리를 모두 받아 둔다. main 에서 Gradle 캐시를 저장하는 job 이 검사와 함께 부른다.
     * qualityCheck 는 실행에만 쓰는 라이브러리를 받지 않아, 이 태스크가 없으면 의존성을 올린 뒤 그것이 캐시에서 빠진다.
     * 새 구성도 저절로 들어오도록 받을 것을 적지 않고 뺄 것을 적는다. rewrite 는 CI 가 돌리지 않는 OpenRewrite 레시피라 뺀다.
     */
    tasks.register("resolveCiDependencies") {
        description = "CI 의 서버 job 이 쓰는 외부 라이브러리를 모두 받아 Gradle 캐시에 둔다."
        val external = configurations
            .filter { it.isCanBeResolved && it.name != "rewrite" }
            .map { configuration ->
                configuration.incoming.artifactView {
                    componentFilter { it is ModuleComponentIdentifier }
                }.files
            }
        doLast {
            val count = external.flatMap { it.files }.toSet().size
            logger.lifecycle("${path}: 외부 라이브러리 파일 ${count}개를 확인했다.")
        }
    }

    fun registerTaggedTest(name: String, descriptionText: String, tag: String, configure: Test.() -> Unit = {}) {
        tasks.register<Test>(name) {
            group = "verification"
            description = descriptionText
            testClassesDirs = sourceSets.getByName("test").output.classesDirs
            classpath = sourceSets.getByName("test").runtimeClasspath
            useJUnitPlatform {
                includeTags(tag)
            }
            // 태그가 없는 모듈도 루트에서 같은 이름으로 태스크가 있어야 ./gradlew <이름> 이 해결된다.
            filter.isFailOnNoMatchingTests = false
            configure()
        }
    }

    /** #359 의 링크 바꿔치기 경쟁을 합성 환경에서 되풀이한다. 시간은 -PlinkRace.seconds 로 준다. CI 에서 돌리지 않는다. */
    registerTaggedTest("linkRaceTest", "실행 공간의 링크 바꿔치기 경쟁(#359)을 합성 환경에서 재현한다.", "link-race") {
        providers.gradleProperty("linkRace.seconds").orNull?.let { systemProperty("linkRace.seconds", it) }
        testLogging.showStandardStreams = true
        outputs.upToDateWhen { false }
    }

    registerTaggedTest("archTest", "ArchUnit 구조 규칙만 검사한다.", "architecture") {
        // 운영과 테스트 클래스를 모두 읽어 기본 힙(512MB)으로는 모자란다. test 태스크와 같은 크기다.
        maxHeapSize = "1g"
    }

    /**
     * 합성 사례로 기억이 답에 반영되는지 모델로 판정한다. 설정 환경 변수가 없으면 그 검사를 건너뛰고 성공으로 끝난다.
     * 방법과 설정 이름은 docs/features/memory/memory/flow.md 의 「답 판정」 이 갖는다. CI 에서 돌리지 않는다.
     */
    registerTaggedTest("memoryJudgeEval", "합성 사례로 기억이 답에 반영되는지 모델로 판정한다. 설정이 없으면 건너뛴다.", "model-eval") {
        maxHeapSize = "1g"
        // 결과가 밖의 모델에 달려 있어 앞선 결과를 다시 쓰지 않는다.
        outputs.upToDateWhen { false }
    }

    registerTaggedTest(
        "memoryEmbeddingEval",
        "실제 임베딩 서비스로 사례 묶음을 하이브리드로 조립해 지표를 남긴다. 주소와 모델이 없으면 건너뛴다.",
        "embedding-eval",
    ) {
        maxHeapSize = "1g"
        // 결과가 밖의 임베딩 서비스에 달려 있어 앞선 결과를 다시 쓰지 않는다.
        outputs.upToDateWhen { false }
    }

    /**
     * 마이그레이션과 저장소 쿼리를 실제 MySQL 에서 검사한다. H2 는 정렬 규칙이 다른 칸의 비교 같은 MySQL 고유의 실패를 내지 않는다.
     * 태스크 이름은 마이그레이션만 말하지만 mysql 태그가 붙은 검사를 모두 돌린다.
     * 서버 접속 값을 환경 변수로 받으므로 직접 부르지 않고 scripts/checks/migrations/check-mysql-migration.ts 로 돌린다.
     */
    registerTaggedTest("mysqlMigrationTest", "마이그레이션과 스키마 검증, 저장소 쿼리를 실제 MySQL 에서 검사한다.", "mysql") {
        // 일반 test 와 같은 수로 나눈다. JVM 마다 DB 를 하나씩 만들어 데이터가 겹치지 않는다(MysqlTestDatabase.shared()).
        maxParallelForks = testForks
        // 전체 MySQL 검사도 Spring 문맥을 보존하므로 일반 test와 같은 힙을 사용한다.
        maxHeapSize = "1g"
        // `@MysqlIntegrationTest` 가 데이터베이스와 컨텍스트 하나를 함께 쓴다. 남은 컨텍스트는 DB 를 직접 만들거나
        // 설정이 다른 검사 몇 개뿐이다(HikariPool-N 의 최댓값으로 센다). 공유 컨텍스트가 클래스 순서 때문에 밀려나 다시 뜨지 않게 한다.
        systemProperty("spring.test.context.cache.maxSize", "6")
        // 결과가 밖의 MySQL 서버에 달려 있어 앞선 결과를 다시 쓰지 않는다.
        outputs.upToDateWhen { false }
    }

    /**
     * 코드 규칙은 config/checkstyle 의 설정 파일 둘이 갖는다.
     * error 는 태스크를 실패시키고 warning 은 보고서에만 남긴다.
     * 규칙과 까닭은 checkstyle.xml 의 주석이, 예외 줄의 모양은 backend/docs/code-architecture.md 의 「코드 규칙의 예외」 절이 갖는다.
     */
    configure<CheckstyleExtension> {
        toolVersion = catalog.versions.checkstyle.get()
        configDirectory.set(rootProject.layout.projectDirectory.dir("config/checkstyle"))
        isIgnoreFailures = false
        maxWarnings = Integer.MAX_VALUE
    }

    tasks.withType<Checkstyle>().configureEach {
        // Checkstyle 은 소스만 읽고 타입을 풀지 않는다. 기본 classpath 를 두면 컴파일이 끝나야 시작하고,
        // core 를 한 줄 고쳐도 모든 모듈의 결과가 빌드 캐시를 잃는다. 컴파일은 qualityCheck 가 따로 부른다.
        classpath = files()
        reports {
            xml.required.set(true)
            html.required.set(false)
        }
    }

    configure<com.diffplug.gradle.spotless.SpotlessExtension> {
        // 기본은 변경 파일만 검사한다. 전체 사본 검증이나 명시적 전체 적용에서만 해제한다.
        if (!providers.gradleProperty("formatAll").map(String::toBoolean).getOrElse(false)) {
            ratchetFrom("origin/main")
        }
        java {
            target("src/main/java/**/*.java", "src/test/java/**/*.java", "src/testFixtures/java/**/*.java")
            eclipse(catalog.versions.eclipse.jdt.get()).configFile(rootProject.file("config/spotless/eclipse-formatter.xml"))
        }
    }

    /**
     * OpenRewrite 는 Checkstyle 규칙 가운데 기계적으로 고칠 수 있는 것만 고친다. 검사는 Checkstyle 이 한다.
     * 레시피와 Checkstyle 규칙의 짝은 이렇다.
     * - ShortenFullyQualifiedTypeReferences: 전체 이름 참조 금지 (fullyQualifiedName)
     * - NeedBraces: NeedBraces
     * - BlankLines: 메서드와 생성자 사이 빈 줄 (EmptyLineSeparator)
     * - UseSlf4j: 직접 만든 로거 금지 (lombokLogger)
     * rewriteRun 은 저장소 전체를 바꾸므로 직접 부르지 않고 rewriteChanged 로 바뀐 파일에만 결과를 남긴다.
     * 사용법은 backend/AGENTS.md 의 「코드 규칙」 절에 있다.
     */
    configure<org.openrewrite.gradle.RewriteExtension> {
        activeRecipe(
            "org.openrewrite.java.ShortenFullyQualifiedTypeReferences",
            "org.openrewrite.staticanalysis.NeedBraces",
            "org.openrewrite.java.format.BlankLines",
            "org.openrewrite.java.migrate.lombok.log.UseSlf4j",
        )
        // Java 레시피가 Kotlin 소스로 읽은 이 빌드 스크립트를 방문하다 IndexOutOfBoundsException 으로 멈춘다.
        exclusion("**/*.kts")
    }

    /**
     * rewriteRun 을 직접 부르면 그 모듈 소스를 바꾸므로 파일을 바꾸기 전에 거절한다.
     * rewriteChanged 로 부르면 모듈을 rewriteTaskPaths 순서로 돌리고, 끝나면 범위 밖을 되돌린다.
     */
    tasks.named("rewriteRun").configure {
        dependsOn(rewriteChangedPrepare)
        finalizedBy(rewriteChangedRestore)
        doFirst {
            if (!gradle.taskGraph.hasTask(":rewriteChanged")) {
                throw GradleException("rewriteRun 은 저장소 전체를 바꾸므로 직접 부르지 않는다. rewriteChanged 를 쓴다.")
            }
            val snapshot = rewriteSnapshot
            val prefix = "${project.name}/"
            val mine = snapshot?.inScope?.filter { it.startsWith(prefix) } ?: emptyList()
            if (mine.isEmpty()) {
                logger.lifecycle("rewriteChanged: ${project.name} 에는 바뀐 Java 파일이 없어 레시피를 돌리지 않는다.")
                throw StopExecutionException()
            }
        }
    }
}

/** 다른 모듈의 테스트가 함께 쓰는 testFixtures 를 그 모듈의 main 과 같은 라이브러리로 컴파일하게 한다. */
fun Project.sharedTestFixtures() {
    apply(plugin = "java-test-fixtures")
    // java-test-fixtures 는 testFixturesImplementation 이 implementation 을 잇지 않는다.
    // 예전 단일 프로젝트의 src/test 는 implementation 을 봤다. fixtures 도 같은 라이브러리를 컴파일해야 한다.
    configurations.named("testFixturesImplementation") {
        extendsFrom(configurations.named("implementation").get())
    }
    configurations.named("testFixturesRuntimeOnly") {
        extendsFrom(configurations.named("runtimeOnly").get())
    }
    configurations.named("testFixturesCompileOnly") {
        extendsFrom(configurations.named("testFixturesAnnotationProcessor").get())
    }
    dependencies {
        add("testFixturesCompileOnly", catalog.lombok)
        add("testFixturesAnnotationProcessor", catalog.lombok)
        add("testFixturesImplementation", catalog.bundles.spring.test)
        add("testImplementation", testFixtures(project))
    }
}

/**
 * 계약(contracts/control-plane)의 영역 폴더 하나에서 응답 record 와 enum 을 만들어 main source set 에 넣는다.
 * 패키지는 com.bifos.assistant.shared.contract.<영역 폴더 이름> 이고 결과는 build/generated/openapi/<영역> 에 두며 커밋하지 않는다.
 * 요청 스키마(이름이 Request 로 끝나는 것)는 만들지 않는다. 요청 record 는 Bean Validation 을 달아 직접 쓴다.
 * 공용 폴더 common 의 스키마를 가리키면 그 스키마는 여기서 다시 만들지 않는다. common 의 생성 작업에 먼저 더하고 importMappings 로 가리킨다.
 * 근거는 docs/features/platform/api-contracts/design.md 의 「2단계: record DTO 생성 (REQ6)」 이 갖는다.
 */
fun Project.contractModels(
    area: String,
    selectedModels: Set<String>? = null,
    commonModels: Set<String> = emptySet(),
    requestOnly: Set<String> = emptySet(),
    propertyNames: Map<String, String> = emptyMap(),
    modelNames: Map<String, String> = emptyMap(),
    schemaNames: Map<String, String> = emptyMap(),
) {
    val contracts = rootProject.layout.projectDirectory.dir("../contracts")
    val specs = contracts.dir("control-plane")
    val areaDir = specs.dir(area)
    val commonDir = specs.dir("common")
    val templates = contracts.dir("templates/java-record")
    val generated = layout.buildDirectory.dir("generated/openapi/$area")
    val taskSuffix = area.replaceFirstChar(Char::uppercase)
    val models = providers.provider {
        selectedModels ?: contractSchemas(areaDir.asFile).keys.filterNot { it.endsWith("Request") || it in requestOnly }
    }
    // 생성기가 쓰는 파서는 폴더로 나뉜 파일 사이의 배열 항목 $ref 를 풀지 못하고 Object 로 만든다(2026-12-25 확인).
    // 그래서 영역 폴더와 공용 폴더를 build 아래에 파일 하나씩으로 합쳐 읽게 한다.
    val staged = layout.buildDirectory.dir("contract-specs/$area")
    val stage = tasks.register("stageContract$taskSuffix") {
        description = "$area 영역에서 만들 스키마와 공용 스키마를 생성기가 읽을 파일로 합친다."
        inputs.dir(areaDir).withPropertyName("area").withPathSensitivity(PathSensitivity.RELATIVE)
        inputs.dir(commonDir).withPropertyName("common").withPathSensitivity(PathSensitivity.RELATIVE)
        inputs.property("models", models)
        outputs.dir(staged)
        doLast {
            val common = contractSchemas(commonDir.asFile)
            staged.get().file("common.yaml").asFile.writeText(mergedContract("common", common, common.keys))
            staged.get().file("$area.spec.yaml").asFile
                .writeText(mergedContract(area, contractSchemas(areaDir.asFile), models.get()))
        }
    }
    val generate = tasks.register<GenerateTask>("generateContract$taskSuffix") {
        group = "build"
        description = "계약의 $area 영역에서 응답 record 를 만든다."
        dependsOn(stage)
        generatorName.set("java")
        library.set("native")
        inputSpec.set(staged.map { it.file("$area.spec.yaml") })
        outputDir.set(generated)
        templateDir.set(templates.asFile.absolutePath)
        modelPackage.set("com.bifos.assistant.shared.contract.$area")
        globalProperties.set(
            models.map { mapOf("models" to it.joinToString(","), "modelDocs" to "false", "modelTests" to "false") }
        )
        configOptions.set(
            mapOf(
                "useJackson3" to "true",
                "useJakartaEe" to "true",
                "openApiNullable" to "false",
                "annotationLibrary" to "none",
                "dateLibrary" to "java8",
                "hideGenerationTimestamp" to "true",
            )
        )
        // 직접 쓴 응답 record 가 시각을 Instant 로 낸다. 생성 record 도 같은 타입이어야 JSON 표기가 그대로다.
        typeMappings.set(mapOf("DateTime" to "Instant", "OffsetDateTime" to "Instant"))
        schemaMappings.set(mapOf("JsonNode" to "tools.jackson.databind.JsonNode") + schemaNames)
        importMappings.set(mapOf("Instant" to "java.time.Instant", "OffsetDateTime" to "java.time.Instant") +
            commonModels.associateWith { "com.bifos.assistant.shared.contract.common.$it" })
        // 응답 칸 이름이 자바 메서드와 겹치면 JSON 이름은 두고 레코드 칸 이름만 바꾼다. 실행 트리의 wait 가 Object.wait 와 겹친다.
        nameMappings.set(propertyNames)
        // 스키마 이름은 응답 JSON 과 웹 타입이 그대로 쓰고, 자바 클래스 이름만 바꾼다. 손글씨 클래스와 단순 이름이 겹치지 않게 하려는 것이다.
        modelNameMappings.set(modelNames)
        // 영역 파일이 공용 스키마를 가리킬 수 있어 합친 파일을 모두 입력으로 둔다.
        inputs.dir(staged).withPropertyName("contracts").withPathSensitivity(PathSensitivity.RELATIVE)
        inputs.dir(templates).withPropertyName("templates").withPathSensitivity(PathSensitivity.RELATIVE)
        // 계약에서 지운 스키마의 생성 소스가 남지 않게 한다.
        doFirst { generated.get().asFile.deleteRecursively() }
    }
    extensions.configure<JavaPluginExtension> {
        sourceSets.named("main") {
            java.srcDir(generate.map { generated.get().dir("src/main/java") })
        }
    }
    // Gradle 은 리소스에서 Java 소스를 제외할 때 생성 소스 폴더도 조회한다.
    tasks.named<ProcessResources>("processResources") {
        dependsOn(generate)
    }
    // 생성 소스는 직접 쓴 코드의 모양 규칙을 받지 않는다. 응답 모양은 응답 검사 테스트가 계약과 대조한다.
    tasks.withType<Checkstyle>().configureEach {
        exclude { it.file.toPath().startsWith(generated.get().asFile.toPath()) }
    }
}

/** 영역 폴더의 도메인 파일에 적힌 스키마다. 줄 머리 들여쓰기로 components.schemas 바로 아래 키마다 글을 자른다. 같은 이름이 두 파일에 있을 수 있다. */
fun contractSchemas(areaDir: File): Map<String, List<String>> {
    val name = Regex("^    ([A-Za-z0-9_]+):")
    val schemas = linkedMapOf<String, MutableList<String>>()
    areaDir.listFiles { file -> file.extension == "yaml" }?.sortedBy { it.name }.orEmpty().forEach { file ->
        var current: MutableList<String>? = null
        file.readLines().dropWhile { it != "  schemas:" }.drop(1)
            .takeWhile { it.isBlank() || it.startsWith("    ") }
            .forEach { line ->
                name.find(line)?.let { current = schemas.getOrPut(it.groupValues[1]) { mutableListOf() }.apply { add("") } }
                current?.let { it[it.lastIndex] += line + "\n" }
            }
    }
    return schemas
}

/** models 와 그것이 가리키는 같은 영역의 스키마를 한 파일로 합친다. 같은 영역의 $ref 는 그 파일 안을, 공용 폴더의 $ref 는 합친 common.yaml 을 가리킨다. */
fun mergedContract(area: String, schemas: Map<String, List<String>>, models: Collection<String>): String {
    val ref = Regex("""[$]ref: *['"]?([^'"#\s]*)#/components/schemas/(\w+)['"]?""")
    val merged = linkedMapOf<String, String>()
    val waiting = ArrayDeque(models)
    while (waiting.isNotEmpty()) {
        val name = waiting.removeFirst()
        if (name in merged) continue
        val text = schemas[name]?.singleOrNull()
            ?: throw GradleException("contracts/control-plane/$area 의 스키마 $name 이 없거나 여러 파일에 있다.")
        merged[name] = ref.replace(text) { match ->
            val (file, target) = match.destructured
            val shared = file.startsWith("../common/")
            if (!shared) waiting += target
            "\$ref: '${if (shared) "./common.yaml" else ""}#/components/schemas/$target'"
        }
    }
    return "openapi: 3.0.3\ninfo:\n  title: $area\n  version: 0.0.0\npaths: {}\ncomponents:\n  schemas:\n" + merged.values.joinToString("")
}

/**
 * 모듈의 순서는 shared, user, core, quality, admin, app 이다. 아래 모듈은 위 모듈을 모른다.
 * 다음에 나눌 기능과 조건은 backend/docs/adr/ADR-20261225-shared-crypto-modules.md 가 갖는다.
 */
project(":shared") {
    sharedTestFixtures()
    dependencies {
        // 계약(contracts/)을 읽어 경로와 오류 코드를 코드와 대조한다. 운영 코드는 계약을 읽지 않는다.
        add("testFixturesApi", catalog.swagger.parser)
        add("testFixturesImplementation", catalog.openapi.request.validator)
        // DB 의 값을 메모리에 두는 공통 캐시(shared.cache)가 쓴다.
        add("implementation", catalog.caffeine)
    }
    // 2단계(계약에서 응답 record 생성)를 마친 영역이다. 영역을 옮기는 PR 이 한 줄씩 더한다.
    val commonModels = setOf("ErrorResponse", "InstructionConfirmView", "InstructionConfirmGuard", "ConnectionStatusView", "AgentBindingStatus", "AgentConnectionResponse", "SkippedSkillResponse") + setOf(
        "ActionView", "ConnectorToolRisk", "ActionStatusView", "ActionBrowserQueueView",
        "BrowserQueueStateView", "AgentLabelView", "DraftActionStatusView", "ContentDraftActionSummary",
        "FinancialActionSummary", "Normalization", "CheckoutActionSummary", "Option",
        "PreparedActionDisplay", "Row", "Notice", "OfferView",
        "LastChoiceView", "OfferCandidate", "OfferRecommendation", "OfferComparison", "OfferVariant", "ChoiceConditions", "ChoiceReward", "ChoiceCombination", "ChoiceConsentView", "ChoiceConsentState", "ChoicePriceChange", "ChoiceShowtimeChange", "ChoiceStage", "ChoiceIntent",
        "PurchaseApprovalView", "PurchasePointsMode", "PurchaseApprovalStatus", "PurchaseFact",
        "PurchaseChoiceGroup", "PurchaseChoiceOption", "PurchasePointChoice", "PurchaseCardChoice",
        "MessageFile", "MessageFileType",
        "FollowUpProposalView", "FollowUpView", "FollowUpStatusView", "FollowUpConfirmView", "FollowUpConfirmState", "FollowUpChatStartView",
        "FollowUpStartView", "FollowUpStartOutcome",
        "ToolsetView", "ToolsetsView", "ToolsetTier",
        "ChatPlace", "BrowserWaitReasonView", "BrowserWaitView",
    )
    contractModels(
        "common",
        selectedModels = commonModels + setOf("ConnectorToolName", "TaskCardProgress"),
        modelNames = mapOf("ConnectorToolName" to "ConnectorToolNameView", "TaskCardProgress" to "TaskCardProgressView"),
    )
    val requestOnly = setOf("PurchaseApprovalDecision", "PurchaseDecision", "OfferChoice")
    contractModels("connectors", commonModels = commonModels, requestOnly = requestOnly)
    val chatModels = setOf(
        "RoomFollowUpView",
        "FinishedKindView", "FinishedStateView",
        "FinishedLine", "FinishedMember", "FinishedDetail", "FinishedItem", "FinishedWorkView",
    )
    contractModels(
        "chat",
        selectedModels = chatModels,
        commonModels = commonModels,
    )
    contractModels(
        "agent",
        selectedModels = setOf(
            "WorkTreeKindView", "WorkTreeColumnView", "WorkTreeWaitView", "WorkTreeStepKindView",
            "WorkTreeNow", "WorkTreeStep", "WorkTreeItem", "WorkTreeView",
            "ApprovalRetryView",
        ),
        commonModels = commonModels,
        schemaNames = mapOf(
            "TaskCardProgress" to "com.bifos.assistant.shared.contract.common.TaskCardProgressView",
        ),
        propertyNames = mapOf("wait" to "waitFor"),
    )
    contractModels(
        "admin",
        selectedModels = setOf(
            "CatalogToolsetView", "EnabledToolsetAgentView", "TaskKnowledgeCleanupReason",
            "InstructionKind", "InstructionSaveReason",
            "InstructionListView", "InstructionView", "InstructionDetailView", "InstructionGuardView", "InstructionVersionView",
        ),
    )
    contractModels("memory")

    /**
     * 계약의 `$ref` 를 한 번 풀어 JSON 한 파일로 쓴다. 테스트 JVM 이 계약을 저마다 풀면 JVM 마다 CI 에서 약 15초가 든다.
     * 입력은 계약 파일과 푸는 코드뿐이라 빌드 캐시에서 다시 쓴다. 까닭은 ContractBundle 의 주석이 갖는다.
     */
    val testFixturesSourceSet = extensions.getByType(SourceSetContainer::class.java).getByName("testFixtures")
    tasks.register<JavaExec>("bundleContract") {
        description = "계약의 \$ref 를 풀어 테스트가 읽을 JSON 한 파일로 쓴다."
        val contracts = rootProject.layout.projectDirectory.dir("../contracts/control-plane")
        val bundle = layout.buildDirectory.file(CONTRACT_BUNDLE)
        classpath = testFixturesSourceSet.runtimeClasspath
        mainClass.set("com.bifos.assistant.shared.contract.ContractBundle")
        inputs.dir(contracts).withPropertyName("contracts").withPathSensitivity(PathSensitivity.RELATIVE)
        outputs.file(bundle).withPropertyName("bundle")
        outputs.cacheIf { true }
        argumentProviders.add(CommandLineArgumentProvider {
            listOf(contracts.file("openapi.yaml").asFile.absolutePath, bundle.get().asFile.absolutePath)
        })
    }
    exportTestClasses()
}

project(":user") {
    dependencies {
        add("implementation", project(":shared"))
    }
    exportTestClasses()
    tasks.named("rewriteRun").configure {
        mustRunAfter(":shared:rewriteRun")
    }
}

project(":core") {
    // 지시문은 DB 자원 옆에 두되 실행할 때는 instructions/ 한 곳에서만 읽는다.
    tasks.named<org.gradle.language.jvm.tasks.ProcessResources>("processResources") {
        exclude("db/instructions/**")
        from("src/main/resources/db/instructions") {
            exclude("README.md")
            into("instructions")
        }
    }
    sharedTestFixtures()
    dependencies {
        add("implementation", project(":shared"))
        add("implementation", project(":user"))
        // 계약 검사 도구와 로그 대역은 shared 의 fixtures 에 있다. core 의 fixtures 를 받는 모듈도 그대로 쓴다.
        add("testFixturesApi", testFixtures(project(":shared")))
        // 로그인 사이트의 SVG 아이콘을 PNG 로 그린다. 다른 라이브러리를 끌어오지 않는다(docs/features/browser/in-chat-login/design.md 의 "그림 처리").
        add("implementation", catalog.jsvg)
        // 개수 상한이 있는 메모리 기억을 키마다 원자적으로 고친다. 엄격하게 오래된 순서로 버리지 않으므로, 하나가 먼저 사라지면 틀리는 곳에는 쓰지 않는다.
        add("implementation", catalog.caffeine)
        // Control Plane 의 MCP 서버가 JSON-RPC 와 프로토콜을 맡긴다. 도구 인자는 등록부가 검사하므로 SDK 가 끌어오는 JSON Schema 검사기는 뺀다.
        addProvider<MinimalExternalModuleDependency, ExternalModuleDependency>("implementation", catalog.mcp.json.jackson3) {
            exclude(group = "com.networknt", module = "json-schema-validator")
        }
    }
    exportTestClasses()
    tasks.named("rewriteRun").configure {
        mustRunAfter(":user:rewriteRun")
    }
}

/** 품질 평가다. core 는 이 모듈을 모른다. core 가 quality 를 부르면 컴파일이 실패한다. */
project(":quality") {
    // 합성 판매처 이름과 사이트 키는 브라우저 이미지와 한 파일을 쓴다.
    tasks.named<ProcessResources>("processResources") {
        from(rootProject.file("../browser/service/synthetic/synthetic-stores.json")) {
            into("quality")
        }
    }
    dependencies {
        add("implementation", project(":shared"))
        add("implementation", project(":user"))
        add("implementation", project(":core"))
        add("testImplementation", testFixtures(project(":core")))
    }
    exportTestClasses()
    tasks.named("rewriteRun").configure {
        mustRunAfter(":core:rewriteRun")
    }
}

project(":admin") {
    dependencies {
        add("implementation", project(":shared"))
        add("implementation", project(":user"))
        add("implementation", project(":core"))
        add("implementation", project(":quality"))
        add("testImplementation", testFixtures(project(":core")))
    }
    exportTestClasses()
    // 관리자 단위 테스트는 통합 테스트라 app 에 있다. 태그가 없는 태스크를 실패로 보지 않는다.
    tasks.withType<Test>().configureEach {
        filter.isFailOnNoMatchingTests = false
    }
    tasks.named("rewriteRun").configure {
        mustRunAfter(":quality:rewriteRun")
    }
}

project(":app") {
    apply(plugin = "org.springframework.boot")
    // dependencies 블록 안의 project() 는 의존 표기라 프로젝트 객체가 아니다.
    val sharedTestClasses = project(":shared").extensions.getByType(SourceSetContainer::class.java).getByName("test").output
    val userTestClasses = project(":user").extensions.getByType(SourceSetContainer::class.java).getByName("test").output
    val coreTestClasses = project(":core").extensions.getByType(SourceSetContainer::class.java).getByName("test").output
    val qualityTestClasses = project(":quality").extensions.getByType(SourceSetContainer::class.java).getByName("test").output
    val adminTestClasses = project(":admin").extensions.getByType(SourceSetContainer::class.java).getByName("test").output
    dependencies {
        add("implementation", project(":shared"))
        add("implementation", project(":user"))
        add("implementation", project(":core"))
        add("implementation", project(":quality"))
        add("implementation", project(":admin"))
        add("testImplementation", testFixtures(project(":core")))
        // 같은 프로젝트의 본 산출물과 부가 산출물을 함께 고르면 capability 가 충돌한다.
        // 클래스 디렉터리를 파일로 넣으면 app 테스트가 core 테스트의 기반 클래스를 상속하고 ArchUnit 이 클래스 파일을 읽는다.
        add("testImplementation", coreTestClasses)
        add("testRuntimeOnly", sharedTestClasses)
        add("testRuntimeOnly", userTestClasses)
        add("testRuntimeOnly", qualityTestClasses)
        add("testRuntimeOnly", adminTestClasses)
        add("testImplementation", catalog.archunit)
    }
    extensions.configure<org.springframework.boot.gradle.dsl.SpringBootExtension>("springBoot") {
        buildInfo()
    }
    // 실행 환경 값이 아니라 빌드 인자에서 읽는다. 로컬 빌드는 모르는 값으로 둔다.
    val sourceCommit = providers.gradleProperty("sourceCommit").orElse("").get()
    require(sourceCommit.isEmpty() || Regex("[0-9a-f]{40}").matches(sourceCommit)) {
        "sourceCommit 은 40자리 소문자 16진수여야 한다"
    }
    tasks.named<ProcessResources>("processResources") {
        inputs.property("sourceCommit", sourceCommit)
        filesMatching("META-INF/fos-source-commit.txt") {
            expand("sourceCommit" to sourceCommit)
        }
    }
    // 실행 가능한 jar 는 bootJar 하나다. plain jar 를 끄면 build/libs 에 bootJar 만 남는다.
    tasks.named<Jar>("jar") {
        enabled = false
    }
    tasks.withType<Test>().configureEach {
        inputs.files(fileTree("config/archunit"))
            .withPropertyName("archunitStore")
            .withPathSensitivity(PathSensitivity.RELATIVE)
    }
    tasks.named("rewriteRun").configure {
        mustRunAfter(":admin:rewriteRun")
    }

    val sourceSets = extensions.getByType(SourceSetContainer::class.java)

    /**
     * Runs the Control Plane on the test runtime classpath so an in-memory database is available.
     * Used by scripts/e2e-smoke.sh; production runs the boot jar with MySQL.
     */
    tasks.register<JavaExec>("smokeRun") {
        group = "application"
        description = "Runs the app against an in-memory database for the end-to-end smoke test."
        dependsOn(tasks.named("classes"), tasks.named("testClasses"))
        mainClass.set("com.bifos.assistant.AssistantApplication")
        classpath = sourceSets.getByName("test").runtimeClasspath
    }

    /**
     * smokeRun 과 같은 classpath 를 Gradle 없이 띄울 수 있게 한 폴더에 모은다.
     * 브라우저 CI 는 이 묶음을 한 job 에서 한 번 만들어 shard 에 나눠 준다. shard 마다 Gradle 이 의존성을 받으면 Maven Central 이 429 로 막는다.
     * 항목마다 classpath 순서 번호를 붙여 옮기고, 그 순서를 classpath.txt 에 적는다. 테스트 자원이 같은 이름의 main 자원보다 앞서는 순서를 지킨다.
     * web/test/browser/fixtures.ts 가 CONTROL_PLANE_SMOKE_BUNDLE 로 이 폴더를 받으면 java 로 바로 띄운다.
     */
    tasks.register<Sync>("smokeBundle") {
        group = "application"
        description = "Collects the smokeRun classpath into one folder so CI can run the app without Gradle."
        val runtime = sourceSets.getByName("test").runtimeClasspath
        dependsOn(runtime)
        into(layout.buildDirectory.dir("smoke-bundle"))
        val entries = runtime.files.mapIndexed { index, file -> "%03d-%s".format(index, file.name) to file }
        for ((name, file) in entries) {
            // 설정 단계에는 아직 만들지 않은 classes 폴더가 있다. jar 가 아니면 폴더로 본다.
            if (file.name.endsWith(".jar")) {
                from(file) { rename { name } }
            } else {
                from(file) { into(name) }
            }
        }
        doLast {
            val root = destinationDir
            val present = entries.map { it.first }.filter { root.resolve(it).exists() }
            root.resolve("classpath.txt").writeText(present.joinToString("\n", postfix = "\n"))
        }
    }
}

rewriteChangedRestore.configure {
    mustRunAfter(rewriteTaskPaths)
}

tasks.register("rewriteChanged") {
    group = "rewrite"
    description = "origin/main 과의 공통 조상 뒤에 바뀐 Java 파일에만 OpenRewrite 레시피 결과를 남긴다."
    dependsOn(rewriteTaskPaths)
    finalizedBy(rewriteChangedRestore)
}

/**
 * 코드 규칙과 포맷을 한 번에 검사하고 모든 소스를 컴파일한다. 파일을 바꾸지 않는다.
 * Draft PR 과 main push 는 백엔드 테스트를 돌리지 않아, 컴파일이 깨졌는지를 이 태스크만 본다.
 * scripts/checks/repo/quality.ts 가 이 태스크와 web 검사를 함께 돌린다.
 * ArchUnit 구조 규칙은 test 가 다른 테스트와 함께 돌리므로 여기에 넣지 않는다. 넣으면 CI 의 한 run 에서 두 번 돈다.
 * 구조 규칙만 볼 때는 archTest 를 따로 부른다.
 */
tasks.register("qualityCheck") {
    group = "verification"
    description = "Checkstyle 코드 규칙과 Spotless 포맷, 컴파일을 한 번에 검사한다. 구조 규칙은 test 와 archTest 가 돌린다."
    val names = listOf("checkstyleMain", "checkstyleTest", "checkstyleTestFixtures", "spotlessCheck", "testClasses", "testFixturesClasses")
    dependsOn(subprojects.flatMap { sub ->
        names.mapNotNull { name -> sub.tasks.findByName(name)?.path }
    })
}


/**
 * -PtestShard 값으로 테스트 클래스 경로(com/bifos/assistant/... 에서 .class 를 뺀 것)를 고른다.
 * <k>/<n> 은 hash 로 n 묶음 가운데 k 번째, 이름은 packages 의 그 묶음, rest 는 어느 묶음에도 들지 않은 나머지다.
 */
fun testShardFilter(shard: String, packages: Map<String, List<String>>): (String) -> Boolean {
    if ('/' in shard) {
        val (index, count) = shard.split("/").map(String::toInt)
        require(count >= 1 && index in 1..count) { "testShard 는 <k>/<n> 이고 1 <= k <= n 이다: $shard" }
        return { name -> Math.floorMod(name.hashCode(), count) == index - 1 }
    }
    require(shard == "rest" || shard in packages) { "testShard 는 ${packages.keys} 나 rest 다: $shard" }
    fun matches(entry: String, name: String) =
        if (entry.endsWith("*")) name.startsWith("com/bifos/assistant/" + entry.removeSuffix("*"))
        else name.startsWith("com/bifos/assistant/$entry/")
    fun groupOf(name: String): String? = packages.flatMap { (group, entries) -> entries.map { group to it } }
        .filter { (_, entry) -> matches(entry, name) }
        .maxByOrNull { (_, entry) -> entry.length }?.first
    if (shard == "rest") {
        return { name -> groupOf(name) == null }
    }
    return { name -> groupOf(name) == shard }
}
