// 코드 규칙: rule-43. 까닭과 예외는 docs/code-rules/INDEX.md를 본다.
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

// Spring Boot Gradle 플러그인이 끌어오는 httpclient5, httpcore5, commons-lang3 를 보안 패치 버전 이상으로 올린다.
// 빌드 스크립트 classpath 에만 걸리고 애플리케이션 런타임에는 영향이 없다.
buildscript {
    dependencies {
        constraints {
            classpath(libs.httpclient5)
            classpath(libs.httpcore5)
            classpath(libs.httpcore5.h2)
            classpath(libs.commons.lang3)
        }
    }
}

plugins {
    id("java")
    id("checkstyle")
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.spring.dependency.management)
    alias(libs.plugins.spotless)
    alias(libs.plugins.openrewrite)
}

group = "com.bifos"
version = "0.1.0-SNAPSHOT"
java.sourceCompatibility = JavaVersion.VERSION_25

// 로컬 JDK 가 25 보다 새로워도 Java 25 API 로만 컴파일한다.
// sourceCompatibility 만으로는 26 이상에만 있는 API 가 로컬에서 통과하고 CI(JDK 25)에서만 깨진다.
tasks.withType<JavaCompile>().configureEach {
    options.release = 25
}

springBoot {
    buildInfo()
}

configurations {
    compileOnly {
        extendsFrom(configurations.annotationProcessor.get())
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation(libs.bundles.spring.boot.starters)

    runtimeOnly(libs.mysql.connector.j)
    implementation(libs.flyway.mysql)

    implementation(libs.jjwt.api)
    runtimeOnly(libs.bundles.jwt)

    implementation(libs.commons.compress)

    // 로그인 사이트의 등록 도메인을 공개 접미사 목록으로 정한다(docs/features/browser/in-chat-login/design.md 의 DECISION15).
    implementation(libs.guava)

    compileOnly(libs.lombok)
    annotationProcessor(libs.lombok)
    testCompileOnly(libs.lombok)
    testAnnotationProcessor(libs.lombok)

    testImplementation(libs.bundles.spring.test)
    testImplementation(libs.archunit)
    // 계약(contracts/)을 읽어 경로와 오류 코드를 코드와 대조한다. 운영 코드는 계약을 읽지 않는다.
    testImplementation(libs.swagger.parser)
    testRuntimeOnly(libs.junit.platform.launcher)
    testRuntimeOnly(libs.h2.database)

    rewrite(platform(libs.openrewrite.recipe.bom))
    rewrite(libs.openrewrite.static.analysis)
    rewrite(libs.openrewrite.migrate.java)

    // Checkstyle 과 OpenRewrite 가 끌어오는 guava 를 보안 패치 버전 이상으로 올린다.
    constraints {
        checkstyle(libs.guava)
        rewrite(libs.guava)
    }
}

// 버전 원본을 테스트 classpath에 싣는다. Java에 별도 버전 상수를 두지 않는다.
tasks.processTestResources {
    from("../hermes/tests/hermes_contract.py") {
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

tasks.test {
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
    maxHeapSize = "1g"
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
 */
val archunitFreezeProperties = listOf(
    "archunit.freeze.refreeze",
    "archunit.freeze.store.default.allowStoreCreation",
    "archunit.freeze.store.default.allowStoreUpdate",
)

tasks.withType<Test>().configureEach {
    archunitFreezeProperties.forEach { name ->
        providers.gradleProperty(name).orNull?.let { systemProperty(name, it) }
    }
    // 검사 메서드의 순서를 바꿔 앞 검사가 남긴 상태를 찾을 때 준다. 예: -Pjunit.jupiter.testmethod.order.default=com.bifos.assistant.testsupport.ReversedMethodNameOrder
    providers.gradleProperty("junit.jupiter.testmethod.order.default").orNull?.let { systemProperty("junit.jupiter.testmethod.order.default", it) }
    // 기억 합성 측정의 기준 파일을 다시 쓰는 속성이다. 절차는 docs/features/memory/memory/README.md 의 「기준 파일」 이 갖는다.
    providers.gradleProperty("memoryEval.writeBaseline").orNull?.let { systemProperty("memoryEval.writeBaseline", it) }
    // 기준 파일만 바뀌어도 테스트가 옛 결과로 건너뛰지 않게 입력으로 둔다.
    // inputs.dir 은 디렉터리가 없으면 태스크 검증이 실패해 기준을 처음 만들 수 없다.
    inputs.files(fileTree("config/archunit/store"))
        .withPropertyName("archunitStore")
        .withPathSensitivity(PathSensitivity.RELATIVE)
    // 테스트가 backend 밖의 파일(hermes/, test/, connectors/ 의 원본)을 입력으로 선언하지 않고 읽는다.
    // 빌드 캐시에서 결과를 가져오면 그 파일만 바뀐 PR 이 테스트를 돌리지 않고 통과하므로 테스트는 캐시하지 않는다.
    outputs.doNotCacheIf("backend 밖의 파일을 선언하지 않고 읽는다") { true }
}

/** #359 의 링크 바꿔치기 경쟁을 합성 환경에서 되풀이한다. 시간은 -PlinkRace.seconds 로 준다. CI 에서 돌리지 않는다. */
tasks.register<Test>("linkRaceTest") {
    group = "verification"
    description = "실행 공간의 링크 바꿔치기 경쟁(#359)을 합성 환경에서 재현한다."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform {
        includeTags("link-race")
    }
    providers.gradleProperty("linkRace.seconds").orNull?.let { systemProperty("linkRace.seconds", it) }
    testLogging.showStandardStreams = true
    outputs.upToDateWhen { false }
}

tasks.register<Test>("archTest") {
    group = "verification"
    description = "ArchUnit 구조 규칙만 검사한다."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform {
        includeTags("architecture")
    }
    // 운영과 테스트 클래스를 모두 읽어 기본 힙(512MB)으로는 모자란다. test 태스크와 같은 크기다.
    maxHeapSize = "1g"
}

/**
 * 합성 사례로 기억이 답에 반영되는지 모델로 판정한다. 설정 환경 변수가 없으면 그 검사를 건너뛰고 성공으로 끝난다.
 * 방법과 설정 이름은 docs/features/memory/memory/README.md 의 「답 판정」 이 갖는다. CI 에서 돌리지 않는다.
 */
tasks.register<Test>("memoryJudgeEval") {
    group = "verification"
    description = "합성 사례로 기억이 답에 반영되는지 모델로 판정한다. 설정이 없으면 건너뛴다."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform {
        includeTags("model-eval")
    }
    maxHeapSize = "1g"
    // 결과가 밖의 모델에 달려 있어 앞선 결과를 다시 쓰지 않는다.
    outputs.upToDateWhen { false }
}

tasks.register<Test>("memoryEmbeddingEval") {
    group = "verification"
    description = "실제 임베딩 서비스로 사례 묶음을 하이브리드로 조립해 지표를 남긴다. 주소와 모델이 없으면 건너뛴다."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform {
        includeTags("embedding-eval")
    }
    maxHeapSize = "1g"
    // 결과가 밖의 임베딩 서비스에 달려 있어 앞선 결과를 다시 쓰지 않는다.
    outputs.upToDateWhen { false }
}

/**
 * 마이그레이션과 저장소 쿼리를 실제 MySQL 에서 검사한다. H2 는 정렬 규칙이 다른 칸의 비교 같은 MySQL 고유의 실패를 내지 않는다.
 * 태스크 이름은 마이그레이션만 말하지만 mysql 태그가 붙은 검사를 모두 돌린다.
 * 서버 접속 값을 환경 변수로 받으므로 직접 부르지 않고 scripts/checks/check-mysql-migration.ts 로 돌린다.
 */
tasks.register<Test>("mysqlMigrationTest") {
    group = "verification"
    description = "마이그레이션과 스키마 검증, 저장소 쿼리를 실제 MySQL 에서 검사한다."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform {
        includeTags("mysql")
    }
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
 * 코드 규칙은 config/checkstyle 의 설정 파일 셋이 갖는다.
 * error 는 태스크를 실패시키고 warning 은 보고서에만 남긴다.
 * 규칙과 까닭은 checkstyle.xml 의 주석이, 기준 갱신 방법은 backend/docs/code-architecture.md 의 「코드 규칙의 기준 파일」 절이 갖는다.
 */
checkstyle {
    toolVersion = libs.versions.checkstyle.get()
    isIgnoreFailures = false
    maxWarnings = Int.MAX_VALUE
}

tasks.withType<Checkstyle>().configureEach {
    reports {
        xml.required = true
        html.required = false
    }
}

/**
 * 코드 규칙과 포맷을 한 번에 검사한다. 파일을 바꾸지 않는다.
 * scripts/checks/quality.ts 가 이 태스크와 web 검사를 함께 돌린다.
 * ArchUnit 구조 규칙은 test 가 다른 테스트와 함께 돌리므로 여기에 넣지 않는다. 넣으면 CI 의 한 run 에서 두 번 돈다.
 * 구조 규칙만 볼 때는 archTest 를 따로 부른다.
 */
tasks.register("qualityCheck") {
    group = "verification"
    description = "Checkstyle 코드 규칙과 Spotless 포맷을 한 번에 검사한다. 구조 규칙은 test 와 archTest 가 돌린다."
    dependsOn("checkstyleMain", "checkstyleTest", "spotlessCheck")
}

spotless {
    // 기본은 변경 파일만 검사한다. 전체 사본 검증이나 명시적 전체 적용에서만 해제한다.
    if (!providers.gradleProperty("formatAll").map(String::toBoolean).getOrElse(false)) ratchetFrom("origin/main")
    java {
        target("src/main/java/**/*.java", "src/test/java/**/*.java")
        eclipse(libs.versions.eclipse.jdt.get()).configFile("config/spotless/eclipse-formatter.xml")
    }
}

/**
 * OpenRewrite 는 Checkstyle 규칙 가운데 기계적으로 고칠 수 있는 것만 고친다. 검사는 Checkstyle 이 한다.
 * 레시피와 Checkstyle 규칙의 짝은 이렇다.
 * - ShortenFullyQualifiedTypeReferences: 전체 이름 참조 금지 (fullyQualifiedName)
 * - NeedBraces: NeedBraces
 * - BlankLines: 메서드와 생성자 사이 빈 줄 (EmptyLineSeparator)
 * - UseSlf4j: 직접 만든 로거 금지 (lombokLogger)
 * rewriteRun 은 저장소 전체를 바꾸므로 직접 부르지 않고 아래 rewriteChanged 로 바뀐 파일에만 결과를 남긴다.
 * 사용법은 backend/AGENTS.md 의 「코드 규칙」 절에 있다.
 */
rewrite {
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
 * rewriteChanged 가 rewriteRun 직전에 저장소 밖에 떠 둔 파일과 범위다.
 * files 는 backend 아래 git 이 무시하지 않는 모든 파일이고, inScope 는 그 가운데 결과를 남길 Java 파일이다.
 */
class RewriteSnapshot(val dir: Path, val files: List<String>, val inScope: Set<String>)

var rewriteSnapshot: RewriteSnapshot? = null

fun gitLines(vararg args: String): List<String> {
    val result = providers.exec {
        workingDir = projectDir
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

val rewriteRunTask = tasks.named("rewriteRun")

/**
 * rewriteRun 이 끝나면 범위 밖 파일을 실행 전 내용으로 되돌린다.
 * rewriteRun 이 실패했으면 범위 안 파일까지 모두 실행 전 내용으로 되돌린다.
 * 실패해도 돌도록 rewriteRun 의 finalizer 로 둔다.
 */
val rewriteChangedRestore = tasks.register("rewriteChangedRestore") {
    description = "rewriteChanged 가 범위 밖 파일을 실행 전 내용으로 되돌린다."
    onlyIf("rewriteChanged 가 실행 전 파일을 떠 두었다") { rewriteSnapshot != null }
    doLast {
        val snapshot = rewriteSnapshot!!
        val succeeded = rewriteRunTask.get().state.failure == null
        val targets = if (succeeded) snapshot.files.filterNot { it in snapshot.inScope } else snapshot.files
        val restored = mutableListOf<String>()
        try {
            targets.forEach { name ->
                val saved = snapshot.dir.resolve(name)
                val current = file(name).toPath()
                if (!Files.isRegularFile(current) || Files.mismatch(saved, current) != -1L) {
                    Files.createDirectories(current.parent)
                    Files.copy(saved, current, StandardCopyOption.REPLACE_EXISTING)
                    restored += name
                }
            }
        } catch (e: Exception) {
            throw GradleException("rewriteChanged: 파일을 되돌리지 못했다. 실행 전 내용이 ${snapshot.dir} 에 남아 있다.", e)
        }
        val fixed = if (succeeded) {
            snapshot.inScope.filter { Files.mismatch(snapshot.dir.resolve(it), file(it).toPath()) != -1L }
        } else {
            emptyList()
        }
        snapshot.dir.toFile().deleteRecursively()
        rewriteSnapshot = null
        if (!succeeded) {
            logger.error("rewriteChanged: rewriteRun 이 실패해 파일 ${restored.size}개를 실행 전 내용으로 되돌렸다.")
            return@doLast
        }
        logger.lifecycle("rewriteChanged: 범위 밖 파일 ${restored.size}개를 실행 전 내용으로 되돌렸다.")
        logger.lifecycle("rewriteChanged: 범위 안에서 고친 파일 ${fixed.size}개.")
        fixed.forEach { logger.lifecycle("  $it") }
    }
}

/**
 * rewriteRun 을 직접 부르면 저장소 전체를 바꾸므로 파일을 바꾸기 전에 거절한다.
 * rewriteChanged 로 부르면 rewriteRun 이 파일을 바꾸기 직전에 범위를 정하고 파일을 떠 둔다.
 * 범위는 HEAD 와 origin/main 의 공통 조상에서 작업 트리까지 바뀐 Java 파일과 추적하지 않는 새 Java 파일이다.
 * 작업 트리와 비교하므로 커밋하지 않은 편집이 있는 파일도 범위에 든다.
 * 범위 안 파일이 없으면 rewriteRun 의 나머지 동작을 건너뛴다.
 */
rewriteRunTask {
    finalizedBy(rewriteChangedRestore)
    doFirst {
        if (!gradle.taskGraph.hasTask(":rewriteChanged")) {
            throw GradleException("rewriteRun 은 저장소 전체를 바꾸므로 직접 부르지 않는다. rewriteChanged 를 쓴다.")
        }
        val base = gitLines("merge-base", "HEAD", "origin/main").single()
        val changed = gitLines("diff", "--name-only", "--relative", base) +
            gitLines("ls-files", "--others", "--exclude-standard")
        val inScope = changed.filter { it.endsWith(".java") && file(it).isFile }.toSortedSet()
        if (inScope.isEmpty()) {
            logger.lifecycle("rewriteChanged: 공통 조상 뒤에 바뀐 Java 파일이 없어 레시피를 돌리지 않는다.")
            throw StopExecutionException()
        }
        val files = gitLines("ls-files", "--cached", "--others", "--exclude-standard").filter { file(it).isFile }
        val dir = Files.createTempDirectory("rewrite-changed-")
        files.forEach { name ->
            val saved = dir.resolve(name)
            Files.createDirectories(saved.parent)
            Files.copy(file(name).toPath(), saved)
        }
        rewriteSnapshot = RewriteSnapshot(dir, files, inScope)
        logger.lifecycle("rewriteChanged: 범위 안 Java 파일 ${inScope.size}개. 실행 전 파일을 $dir 에 떠 두었다.")
    }
}

tasks.register("rewriteChanged") {
    group = "rewrite"
    description = "origin/main 과의 공통 조상 뒤에 바뀐 Java 파일에만 OpenRewrite 레시피 결과를 남긴다."
    // rewriteChangedRestore 는 rewriteRun 의 finalizer 로만 둔다. dependsOn 에 넣으면 rewriteRun 이 실패할 때 함께 취소된다.
    dependsOn(rewriteRunTask)
}

tasks.jar {
    enabled = false
}

/**
 * Runs the Control Plane on the test runtime classpath so an in-memory database is available.
 * Used by scripts/e2e-smoke.sh; production runs the boot jar with MySQL.
 */
tasks.register<JavaExec>("smokeRun") {
    group = "application"
    description = "Runs the app against an in-memory database for the end-to-end smoke test."
    dependsOn(tasks.classes, tasks.testClasses)
    mainClass.set("com.bifos.assistant.AssistantApplication")
    classpath = sourceSets["test"].runtimeClasspath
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
    val runtime = sourceSets["test"].runtimeClasspath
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
