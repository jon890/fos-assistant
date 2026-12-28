import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import {
  cpSync,
  mkdirSync,
  mkdtempSync,
  readFileSync,
  realpathSync,
  renameSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { tmpdir } from "node:os";
import { dirname, join } from "node:path";
import test, { type TestContext } from "node:test";
import { BASELINE, countUntyped } from "./check-untyped-code.ts";
import { SIGNATURES, signatureLines } from "./untyped-code/signatures.ts";

const ROOT = join(import.meta.dirname, "../..");
const JAVA = "backend/core/src/main/java/com/bifos/assistant";
const OLD = `${JAVA}/Old.java`;

/** 검사 스크립트와 Java 파일, 기준을 둔 임시 저장소를 만든다. */
function repository(
  t: TestContext,
  sources: Record<string, string>,
  baseline: object,
  signatures: object = {},
) {
  const root = realpathSync(mkdtempSync(join(tmpdir(), "untyped-code-")));
  t.after(() => rmSync(root, { recursive: true, force: true }));
  cpSync(join(ROOT, "scripts/checks"), join(root, "scripts/checks"), {
    recursive: true,
  });
  cpSync(join(ROOT, "scripts/lib"), join(root, "scripts/lib"), {
    recursive: true,
  });
  const write = (file: string, content: string) => {
    mkdirSync(dirname(join(root, file)), { recursive: true });
    writeFileSync(join(root, file), content);
  };
  for (const [file, source] of Object.entries(sources)) write(file, source);
  write(BASELINE, JSON.stringify({ exceptions: {}, counts: {}, ...baseline }));
  write(
    SIGNATURES,
    JSON.stringify({ exceptions: {}, files: {}, ...signatures }),
  );
  const run = (script: string, args: string[], env = {}) => {
    const result = spawnSync(
      process.execPath,
      [join(root, "scripts/checks", script), ...args],
      { encoding: "utf8", env: { ...process.env, ...env } },
    );
    return { status: result.status, output: result.stdout + result.stderr };
  };
  return {
    root,
    write,
    run,
    check: () => run("check-untyped-code.ts", ["check"]),
    fix: () => run("check-untyped-code.ts", ["fix"]),
    fixSignatures: () => run("check-untyped-code.ts", ["fix-signatures"]),
    signatures: () => JSON.parse(readFileSync(join(root, SIGNATURES), "utf8")),
    baseline: () => JSON.parse(readFileSync(join(root, BASELINE), "utf8")),
  };
}

const EQUALS = (count: number) =>
  `class A { boolean a(String v) { return ${Array(count).fill('"x".equals(v)').join(" || ")}; } }`;

/** 막는 종류를 정한 수만큼 가진 소스다. */
const MAPS = (count: number) =>
  `class A { ${Array.from({ length: count }, (_, i) => `Map<?, ?> m${i};`).join(" ")} }`;

test("Map 을 돌려주는 메서드와 그 밖의 Map 을 나눠 센다", () => {
  const source = `
    record View(Map<String, Object> body) {}
    interface Port { Map<String,Object> read(String id); }
    class A {
      private final Map<String, Object> field = new HashMap<>();
      public static Map<String, Object> made() { return field; }
      Optional<Map<
          String, Object>> wrapped() { return null; }
      Map<Long, Map<String, Object>> nested() { return null; }
      Map<Map<String, Object>, List<String>> asKey() { return null; }
      void take(Map<String, Object> body, String other) {}
    }`;
  assert.deepEqual(countUntyped(source), { stringObjectMap: 8, mapReturn: 5 });
});

test("타입 인자를 적어 부르는 것은 돌려주는 메서드로 세지 않는다", () => {
  const source = `
    var a = List.<Map<String, Object>>of();
    var b = Map.<String, Map<String, Object>>of();
    public <T> Map<String, Object> made(T value) { return null; }`;
  assert.deepEqual(countUntyped(source), { stringObjectMap: 3, mapReturn: 1 });
});

test("주석과 문자열 안의 글은 세지 않는다", () => {
  const source = `
    /** Map<String, Object> 와 "a".equals(b), Map<?, ?> */
    // body.put("status", "ok")
    String text = "// Map<String, Object>";
    String block = """
        "a".equals(b) Map<?, ?>
        """;
    char quote = '"';`;
  assert.deepEqual(countUntyped(source), {});
});

test("물음표 Map 과 글자 비교를 센다", () => {
  const source = `
    if (value instanceof Map<?, ?> map && "a".equals(kind)
        || "b"
            .equals(kind) || kind.equals(OTHER)) {}`;
  assert.deepEqual(countUntyped(source), { wildcardMap: 1, literalEquals: 2 });
});

test("status 칸에 글자를 직접 넣은 곳만 센다", () => {
  const literal = [
    'body.put("status", "ok");',
    'Map.of("status", "done", "message", text);',
    'Map.of("saved", call(a, b), "status", "done");',
    'body.put("status", late ? "TIMED_OUT" : line.name());',
    'Map.entry("status", "ok");',
    'Map.<String, Object>of("status", "ok");',
    'Map.<String, List<Object>>of("saved", 1, "status", "ok");',
  ];
  for (const source of literal)
    assert.deepEqual(countUntyped(source), { literalStatus: 1 }, source);
  const typed = [
    'body.put("status", status.name());',
    'body.put("status", read(node, "state"));',
    'Set.of("job", "status", "stamp");',
    'Map.of("kind", "status", "other", 1);',
    'firstText(root, "status", "state");',
  ];
  for (const source of typed)
    assert.deepEqual(countUntyped(source), {}, source);
});

test("기준보다 늘면 실패하고 무엇으로 바꿀지 알린다", (t) => {
  const repo = repository(
    t,
    { [OLD]: MAPS(2) },
    { counts: { [OLD]: { wildcardMap: 1 } } },
  );
  const { status, output } = repo.check();
  assert.equal(status, 1);
  assert.ok(output.includes(OLD), output);
  assert.match(output, /1 -> 2.*record/);
});

test("글자 비교만 늘면 통과하고 파일마다 늘어난 수와 줄 번호를 알린다", (t) => {
  const added = `${JAVA}/New.java`;
  const repo = repository(
    t,
    {
      [OLD]: EQUALS(3),
      [added]: 'class A {\n  void a() { body.put("status", "ok"); }\n}',
    },
    { counts: { [OLD]: { literalEquals: 1 } } },
  );
  const { status, output } = repo.check();
  assert.equal(status, 0, output);
  // check-local.ts 는 통과한 단계에서 `알림:` 으로 시작하는 줄만 보이므로 필요한 글이 모두 그 줄에 있어야 한다.
  assert.match(output, /^알림: "글자"\.equals\(\.\.\.\) .*2 늘었다.*enum/m);
  assert.match(output, /^알림: .*\/Old\.java: 1 -> 3 \(\+2\).*줄: 1$/m);
  assert.match(output, /^알림: "status" .*1 늘었다/m);
  assert.match(output, /^알림: .*\/New\.java: 0 -> 1 \(\+1\).*줄: 2$/m);
  assert.doesNotMatch(output, /실패|이어받아 통과했다/);
});

test("Map 과 글자 비교가 함께 늘면 Map 때문에 실패하고 글자 비교는 알림으로 보인다", (t) => {
  const repo = repository(
    t,
    { [OLD]: MAPS(1), [`${JAVA}/New.java`]: EQUALS(1) },
    {},
  );
  const { status, output } = repo.check();
  assert.equal(status, 1);
  assert.match(output, /Map<\?, \?>: 0 -> 1/);
  assert.match(output, /^알림: .*\/New\.java: 0 -> 1/m);
  assert.doesNotMatch(
    output,
    /^ .*equals/m,
    "글자 비교는 실패 글에 넣지 않는다",
  );
});

test("fix 는 글자 비교가 늘어도 줄어든 기준을 낮추고 늘어난 파일의 기준은 올리지 않는다", (t) => {
  const added = `${JAVA}/New.java`;
  const less = `${JAVA}/Less.java`;
  const repo = repository(
    t,
    { [OLD]: EQUALS(4), [added]: EQUALS(2), [less]: EQUALS(1) + MAPS(1) },
    {
      counts: {
        [OLD]: { literalEquals: 1 },
        [less]: { literalEquals: 2, wildcardMap: 3 },
      },
    },
  );
  const { status, output } = repo.fix();
  assert.equal(status, 0, output);
  assert.deepEqual(repo.baseline().counts, {
    [less]: { wildcardMap: 1, literalEquals: 1 },
    [OLD]: { literalEquals: 1 },
  });
  assert.match(output, /^알림: .*\/Old\.java: 1 -> 4/m);
  assert.match(output, /^알림: .*\/New\.java: 0 -> 2/m);
});

test("fix 는 Map 이 늘면 글자 비교의 기준도 낮추지 않는다", (t) => {
  const counts = { [OLD]: { literalEquals: 3 } };
  const repo = repository(t, { [OLD]: EQUALS(1) + MAPS(1) }, { counts });
  assert.equal(repo.fix().status, 1);
  assert.deepEqual(repo.baseline().counts, counts);
});

test("글자 비교도 파일을 나누면 줄어든 수를 이어받아 늘었다고 알리지 않는다", (t) => {
  const added = `${JAVA}/New.java`;
  const repo = repository(
    t,
    { [OLD]: EQUALS(1), [added]: EQUALS(2) },
    { counts: { [OLD]: { literalEquals: 3 } } },
  );
  const { status, output } = repo.check();
  assert.equal(status, 0, output);
  assert.match(
    output,
    /^알림:   .*\/New\.java: 0 -> 2 \(\+2\)\. 지금 있는 줄: 1$/m,
  );
  assert.match(output, /equals.* 2 늘었지만 .*줄어든 수\(2\)를 이어받아/);
  assert.doesNotMatch(output, /기준보다 2 늘었다/);
  assert.equal(repo.fix().status, 0);
  assert.deepEqual(repo.baseline().counts, {
    [added]: { literalEquals: 2 },
    [OLD]: { literalEquals: 1 },
  });
});

test("새 파일의 상한은 0 이다", (t) => {
  const file = `${JAVA}/New.java`;
  const repo = repository(
    t,
    { [file]: "class A { Map<String, Object> fields() { return null; } }" },
    {},
  );
  const { status, output } = repo.check();
  assert.equal(status, 1);
  assert.match(output, /돌려주는 메서드: 0 -> 1.*record/);
});

test("줄어든 것은 알리기만 하고 fix 가 숫자를 낮춘다", (t) => {
  const gone = `${JAVA}/Gone.java`;
  const repo = repository(
    t,
    { [OLD]: EQUALS(1) },
    { counts: { [OLD]: { literalEquals: 3 }, [gone]: { wildcardMap: 1 } } },
  );
  const { status, output } = repo.check();
  assert.equal(status, 0, output);
  assert.match(output, /^알림: 기준보다 줄어든 파일이 2개다/m);
  assert.equal(repo.baseline().counts[OLD].literalEquals, 3);
  assert.equal(repo.fix().status, 0);
  assert.deepEqual(repo.baseline().counts, { [OLD]: { literalEquals: 1 } });
  assert.doesNotMatch(repo.check().output, /알림/);
});

test("fix 는 늘어난 것이 있으면 기준을 쓰지 않고 실패한다", (t) => {
  const counts = { [OLD]: { wildcardMap: 1, literalEquals: 1 } };
  const repo = repository(
    t,
    { [OLD]: MAPS(2), [`${JAVA}/New.java`]: MAPS(1) },
    { counts },
  );
  const { status, output } = repo.fix();
  assert.equal(status, 1);
  assert.match(output, /기준의 수를 올리지 않고/);
  assert.doesNotMatch(output, /rebuild/, "평소에는 rebuild 를 권하지 않는다");
  assert.deepEqual(repo.baseline().counts, counts);
});

test("rebuild 는 늘어난 수와 새 파일까지 지금 수로 새로 쓰고 예외는 남긴다", (t) => {
  const added = `${JAVA}/New.java`;
  const edge = `${JAVA}/Edge.java`;
  const exceptions = { [edge]: "외부 응답 JSON 을 우리 타입으로 바꾼다" };
  const repo = repository(
    t,
    { [OLD]: MAPS(3), [added]: MAPS(2), [edge]: MAPS(5) },
    { exceptions, counts: { [OLD]: { wildcardMap: 1, literalEquals: 4 } } },
  );
  assert.equal(repo.check().status, 1);
  const { status, output } = repo.run("check-untyped-code.ts", ["rebuild"]);
  assert.equal(status, 0, output);
  assert.match(output, /받아들인 늘어난 수: 2건/);
  assert.match(output, /New\.java\n.*Map<\?, \?>: 0 -> 2/);
  assert.match(output, /Old\.java\n.*Map<\?, \?>: 1 -> 3/);
  assert.doesNotMatch(
    output,
    /Edge\.java|equals/,
    "예외와 줄어든 수는 빼고 보인다",
  );
  assert.deepEqual(repo.baseline(), {
    exceptions,
    counts: { [added]: { wildcardMap: 2 }, [OLD]: { wildcardMap: 3 } },
  });
  assert.equal(repo.check().status, 0);
});

test("파일을 나누면 새 파일들이 옛 파일에서 줄어든 수를 이어받는다", (t) => {
  const first = `${JAVA}/task/First.java`;
  const second = OLD.replace("backend/core/", "backend/task/").replace(
    "Old",
    "Second",
  );
  const counts = { [OLD]: { wildcardMap: 5 } };
  const repo = repository(
    t,
    { [OLD]: MAPS(1), [first]: MAPS(2), [second]: MAPS(2) },
    { counts },
  );
  const passed = repo.check();
  assert.equal(passed.status, 0, passed.output);
  assert.match(
    passed.output,
    /^알림: Map<\?, \?> 가 4 늘었지만 다른 파일에서 줄어든 수\(4\)를 이어받아/m,
  );
  for (const name of ["First", "Second"])
    assert.match(
      passed.output,
      new RegExp(
        `^알림:   .*/${name}\\.java: 0 -> 2 \\(\\+2\\)\\. 지금 있는 줄: 1$`,
        "m",
      ),
    );
  repo.write(second, MAPS(3));
  const over = repo.check();
  assert.equal(over.status, 1, "나누며 전체 합이 늘면 실패한다");
  assert.match(over.output, /전체에서 5 늘고 4 줄어/);
  repo.write(second, MAPS(2));
  assert.equal(repo.fix().status, 0);
  assert.deepEqual(repo.baseline().counts, {
    [OLD]: { wildcardMap: 1 },
    [first]: { wildcardMap: 2 },
    [second]: { wildcardMap: 2 },
  });
});

test("이름까지 바꿔 옮긴 파일도 옛 파일의 수를 이어받는다", (t) => {
  const repo = repository(
    t,
    { [`${JAVA}/task/Renamed.java`]: MAPS(2) },
    { counts: { [OLD]: { wildcardMap: 2 } } },
  );
  assert.equal(repo.check().status, 0);
});

test("코드를 기준에 있던 파일로 모아도 종류마다 전체 합이 같으면 통과한다", (t) => {
  const other = `${JAVA}/Other.java`;
  const repo = repository(
    t,
    { [OLD]: "class A {}", [other]: MAPS(3) },
    { counts: { [OLD]: { wildcardMap: 2 }, [other]: { wildcardMap: 1 } } },
  );
  const passed = repo.check();
  assert.equal(passed.status, 0, passed.output);
  assert.match(passed.output, /^알림:   .*\/Other\.java: 1 -> 3 \(\+2\)/m);
  repo.write(other, MAPS(4));
  const over = repo.check();
  assert.equal(over.status, 1, "모으며 전체 합이 늘면 실패한다");
  assert.match(over.output, /전체에서 3 늘고 2 줄어/);
  repo.write(other, MAPS(3));
  assert.equal(repo.fix().status, 0);
  assert.deepEqual(repo.baseline().counts, { [other]: { wildcardMap: 3 } });
});

test("다른 종류에서 줄어든 수는 이어받지 못한다", (t) => {
  const other = `${JAVA}/Other.java`;
  const repo = repository(
    t,
    { [OLD]: "class A {}", [other]: MAPS(1) },
    { counts: { [OLD]: { literalEquals: 3 } } },
  );
  assert.equal(repo.check().status, 1, "글자 비교가 줄어도 Map 은 늘지 못한다");
});

test("실패 글은 그 종류가 있는 줄 번호를 알린다", (t) => {
  const repo = repository(
    t,
    {
      [OLD]: `/* 주석
   두 줄 */
class A {
  String text = """
      Map<?, ?> a
      """;
  Map<?, ?> one;
  Map<
      ?, ?> two;
  boolean a(String v) { return "x".equals(v); }
}`,
    },
    { counts: { [OLD]: { literalEquals: 1 } } },
  );
  const { status, output } = repo.check();
  assert.equal(status, 1);
  assert.match(output, /지금 있는 줄: 7, 8$/m);
  assert.equal(output.match(/지금 있는 줄/g)?.length, 1);
});

for (const [where, moved] of [
  ["패키지", `${JAVA}/task/Old.java`],
  ["Gradle 모듈", OLD.replace("backend/core/", "backend/task/")],
])
  test(`이름 그대로 다른 ${where}로 옮긴 파일은 앞 경로의 수를 이어받는다`, (t) => {
    const repo = repository(
      t,
      { [OLD]: MAPS(2) },
      { counts: { [OLD]: { wildcardMap: 2 } } },
    );
    mkdirSync(join(repo.root, dirname(moved)), { recursive: true });
    renameSync(join(repo.root, OLD), join(repo.root, moved));
    const passed = repo.check();
    assert.equal(passed.status, 0, passed.output);
    assert.deepEqual(repo.baseline().counts, { [OLD]: { wildcardMap: 2 } });
    repo.write(moved, MAPS(3));
    const grown = repo.check();
    assert.equal(grown.status, 1, "옮기며 늘린 것은 실패한다");
    assert.match(grown.output, /2 -> 3/);
    repo.write(moved, MAPS(2));
    assert.equal(repo.fix().status, 0);
    assert.deepEqual(repo.baseline().counts, { [moved]: { wildcardMap: 2 } });
  });

test("옛 파일이 남아 있으면 같은 이름의 파일로 기준의 경로를 옮기지 않는다", (t) => {
  const copy = `${JAVA}/task/Old.java`;
  const repo = repository(
    t,
    { [OLD]: "class A {}", [copy]: MAPS(1) },
    { counts: { [OLD]: { literalEquals: 1 } } },
  );
  const { status, output } = repo.check();
  assert.equal(status, 1);
  assert.match(output, /0 -> 1/);
});

test("옮긴 경계 파일은 예외도 이어받는다", (t) => {
  const repo = repository(
    t,
    { [OLD.replace("backend/core/", "backend/task/")]: MAPS(4) },
    { exceptions: { [OLD]: "외부 응답 JSON 을 우리 타입으로 바꾼다" } },
  );
  assert.equal(repo.check().status, 0);
});

test("예외는 까닭이 있어야 하고 셀 것이 없어지면 fix 가 뺀다", (t) => {
  const repo = repository(
    t,
    { [OLD]: MAPS(4) },
    { exceptions: { [OLD]: "외부 응답 JSON 을 우리 타입으로 바꾼다" } },
  );
  assert.equal(repo.check().status, 0);
  repo.write(
    BASELINE,
    JSON.stringify({ exceptions: { [OLD]: " " }, counts: {} }),
  );
  const empty = repo.check();
  assert.equal(empty.status, 1);
  assert.match(empty.output, /까닭이 비어 있다/);
  repo.write(OLD, "class A {}");
  assert.equal(repo.fix().status, 0);
  assert.deepEqual(repo.baseline().exceptions, {});
});

test("quality.ts check 는 백엔드 검사를 건너뛰어도 늘어난 것을 막는다", (t) => {
  const repo = repository(t, { [OLD]: MAPS(1) }, {});
  mkdirSync(join(repo.root, "web/node_modules"), { recursive: true });
  // lint 와 포맷은 통과한 것으로 둔다.
  repo.write("bin/pnpm", "#!/bin/bash\nexit 0\n");
  spawnSync("chmod", ["+x", join(repo.root, "bin/pnpm")]);
  const env = { PATH: `${join(repo.root, "bin")}:${process.env.PATH}` };
  const run = () =>
    repo.run("repo/quality.ts", ["check", "--skip-backend"], env);
  const failed = run();
  assert.equal(failed.status, 1, failed.output);
  assert.match(failed.output, /타입 없는 코드 \(check-untyped-code\): 실패/);
  repo.write(OLD, "class A {}");
  const passed = run();
  assert.equal(passed.status, 0, passed.output);
});

test("인자와 반환, 필드, record 의 칸에 쓴 타입 없는 JSON 을 센다", () => {
  const source = `
    import tools.jackson.databind.JsonNode;
    @Import({A.class, B.class})
    public record View<T>(@Field(type = JsonNode.class) JsonNode body,
        List<ObjectNode> items) implements Reader<JsonNode> {
      private static final JsonNode EMPTY = read(JsonNode.class);
      View { Objects.requireNonNull(body); }
      interface Port { Optional<JsonNode> read(ArrayNode ids); }
      private static ObjectNode of(ObjectNode... parts) { return null; }
      void work() { record Local(JsonNode inner) { JsonNode copy() { return inner; } } }
    }`;
  assert.deepEqual(
    signatureLines(source, false),
    [4, 5, 6, 8, 8, 9, 9, 10, 10],
  );
});

test("지역 변수와 형 변환, 필드의 초기값, 주석은 선언으로 세지 않는다", () => {
  const source = `
    /** JsonNode */
    class A {
      private final Function<String, String> read = text -> {
        JsonNode node = json.readTree(text);
        return ((ObjectNode) node).asString();
      };
      private final Port port = new Port() { public JsonNode read() { return null; } };
      void work() {
        for (JsonNode one : all) { if (one instanceof ArrayNode list) use(list); }
        all.forEach((JsonNode one) -> use(one));
        Map<String, Object> body = Map.of();
      }
      int after;
    }`;
  assert.deepEqual(signatureLines(source, true), []);
});

test("Map<String, Object> 선언은 테스트 코드에서만 이 목록이 센다", () => {
  const source =
    "class A { Map<String, Object> body(String id) { return x; } }";
  assert.deepEqual(signatureLines(source, true), [1]);
  assert.deepEqual(signatureLines(source, false), []);
});

const NODES = (count: number) =>
  `class A { ${Array.from({ length: count }, (_, i) => `JsonNode n${i};`).join(" ")} }`;

for (const source of ["main", "test", "testFixtures"])
  test(`목록에 없는 ${source} 파일에 타입 없는 JSON 이 생기면 고치는 방법과 함께 실패한다`, (t) => {
    const file = `backend/core/src/${source}/java/New.java`;
    // 다른 파일에서 줄어든 수를 이어받지 못한다.
    const repo = repository(
      t,
      { [OLD]: NODES(1), [file]: NODES(1) },
      {},
      { files: { [OLD]: 5 } },
    );
    const { status, output } = repo.check();
    assert.equal(status, 1);
    assert.match(output, /New\.java: 0 -> 1\. 지금 있는 줄: 1/);
    assert.match(output, /record.*\n.*이름 있는 만들기 함수/);
    assert.equal(repo.fixSignatures().status, 1, "fix 가 수를 올리지 않는다");
    assert.deepEqual(repo.signatures().files, { [OLD]: 1 });
  });

test("목록에 있는 파일도 수가 늘면 실패하고 줄면 알린다", (t) => {
  const files = { [OLD]: 2 };
  const repo = repository(t, { [OLD]: NODES(3) }, {}, { files });
  assert.equal(repo.check().status, 1);
  repo.write(OLD, NODES(1));
  const { status, output } = repo.check();
  assert.equal(status, 0, output);
  assert.match(output, /^알림: .*줄어든 파일이 1개/m);
});

test("다 없앤 파일이나 지운 파일의 줄이 남으면 실패하고 fix-signatures 가 지운다", (t) => {
  const gone = `${JAVA}/Gone.java`;
  const counts = { [OLD]: { literalEquals: 3 } };
  const repo = repository(
    t,
    { [OLD]: "class A {}" },
    { counts },
    { files: { [OLD]: 1, [gone]: 1 } },
  );
  const { status, output } = repo.check();
  assert.equal(status, 1);
  assert.match(output, /줄을 지운다[\s\S]*Old\.java\n.*Gone\.java/);
  assert.equal(repo.fixSignatures().status, 0);
  assert.deepEqual(repo.signatures().files, {});
  assert.deepEqual(repo.baseline().counts, counts, "기준 파일은 그대로 둔다");
  assert.equal(repo.check().status, 0);
});

test("이름 그대로 옮긴 파일은 타입 없는 JSON 의 수를 이어받고 이름을 바꾸면 이어받지 못한다", (t) => {
  const moved = `${JAVA}/task/Old.java`;
  const repo = repository(
    t,
    { [moved]: NODES(2) },
    {},
    { files: { [OLD]: 2 } },
  );
  const passed = repo.check();
  assert.equal(passed.status, 0, passed.output);
  assert.equal(repo.fixSignatures().status, 0);
  assert.deepEqual(repo.signatures().files, { [moved]: 2 });
  renameSync(
    join(repo.root, moved),
    join(repo.root, `${JAVA}/task/Renamed.java`),
  );
  assert.equal(repo.check().status, 1);
});

test("처음 읽는 파일의 예외는 까닭이 있어야 하고 쓰지 않으면 실패한다", (t) => {
  const repo = repository(
    t,
    { [OLD]: NODES(4) },
    {},
    { exceptions: { [OLD]: "바깥 응답을 처음 읽는다" } },
  );
  const passed = repo.check();
  assert.equal(passed.status, 0, passed.output);
  repo.write(OLD, "class A {}");
  assert.equal(repo.check().status, 1);
  repo.write(OLD, NODES(4));
  repo.write(
    SIGNATURES,
    JSON.stringify({ exceptions: { [OLD]: " " }, files: {} }),
  );
  const empty = repo.check();
  assert.equal(empty.status, 1);
  assert.match(empty.output, /까닭이 비어 있다/);
});
