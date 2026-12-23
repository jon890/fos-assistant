/**
 * Control Plane 을 Gradle 없이 띄우는 명령을 만든다.
 *
 * <p>`smokeRun` 은 띄울 때마다 Gradle 이 설정과 의존성 확인을 다시 하므로 재기동이 느리다. 그래서 `smokeBundle` 로
 * `smokeRun` 과 같은 classpath 를 한 폴더에 한 번 모으고, 기동과 재기동은 그 폴더를 java 로 바로 띄운다.
 * 브라우저 테스트(`web/test/browser/fixtures.ts`)가 CI 에서 쓰는 방식과 같다.
 */
import { readFileSync } from "node:fs";
import { delimiter, join, resolve } from "node:path";

export const MAIN_CLASS = "com.bifos.assistant.AssistantApplication";

/**
 * `smokeBundle` 이 만든 폴더의 `classpath.txt` 순서대로 classpath 를 이어 java 명령을 만든다. 순서가 자원의 우선순위다.
 * 묶음은 저장소의 Java 로 컴파일되므로 PATH 의 java 대신 `javaHome` 의 java 를 쓴다.
 */
export function smokeBundleCommand(
  bundleDir: string,
  javaHome: string,
): [string, string[]] {
  const root = resolve(bundleDir);
  const classpath = readFileSync(join(root, "classpath.txt"), "utf8")
    .split("\n")
    .filter((entry) => entry !== "")
    .map((entry) => join(root, entry))
    .join(delimiter);
  return [join(javaHome, "bin/java"), ["-cp", classpath, MAIN_CLASS]];
}
