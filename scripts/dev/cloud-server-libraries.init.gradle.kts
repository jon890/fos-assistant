// cloud-session-setup.ts 가 서버 라이브러리를 미리 받을 때 쓰는 Gradle init script 다. 컴파일과 테스트는 하지 않는다.
// 하나를 받지 못해도 나머지를 계속 받고, 받지 못한 것마다 MISSING 줄을 하나씩 낸다. 그 줄은 cloud-session-setup.ts 가 읽는다.
import org.gradle.api.artifacts.component.ModuleComponentIdentifier

allprojects {
    tasks.register("downloadLibraries") {
        notCompatibleWithConfigurationCache("실행할 때 configuration 을 읽는다")
        doLast {
            configurations.filter { it.isCanBeResolved }.forEach { configuration ->
                val artifacts = configuration.incoming.artifactView {
                    lenient(true)
                    componentFilter { it is ModuleComponentIdentifier }
                }.artifacts
                artifacts.artifacts.forEach { it.file }
                artifacts.failures.forEach { println("MISSING ${it.message?.lines()?.first()}") }
            }
        }
    }
}
