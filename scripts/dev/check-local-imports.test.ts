import assert from "node:assert/strict";
import test from "node:test";
import { duplicateImports } from "./check-local-imports.ts";

const java = (...lines: string[]) => lines.join("\n");

test("같은 import 와 static import 가 다시 나오면 줄 번호와 그 줄을 알린다", () => {
  assert.deepEqual(
    duplicateImports(
      java(
        "package demo;",
        "",
        "import static demo.Names.of;",
        "import java.util.List;",
        "import java.util.Map;",
        "import java.util.List;",
        "import static demo.Names.of; // 합치며 남은 줄",
        "",
        "class A {}",
      ),
    ),
    [
      { line: 6, first: 4, text: "import java.util.List;" },
      { line: 7, first: 3, text: "import static demo.Names.of;" },
    ],
  );
});

test("이름이 비슷한 import 와 이름이 같은 static import 는 중복으로 보지 않는다", () => {
  assert.deepEqual(
    duplicateImports(
      java(
        "import demo.Names;",
        "import demo.NamesExtra;",
        "import demo.other.Names;",
        "import demo.Outer.Inner;",
        "import static demo.Outer.Inner;",
      ),
    ),
    [],
  );
});

test("주석과 문자열, 텍스트 블록 안의 import 는 세지 않고 뒤의 줄 번호도 밀리지 않는다", () => {
  assert.deepEqual(
    duplicateImports(
      java(
        "import demo.A;",
        "// import demo.A;",
        "/*",
        "import demo.A;",
        "*/",
        "import demo.B;",
        "class C {",
        '  String url = "http://example.test/*";',
        "  char quote = '\"';",
        '  String code = """',
        "import demo.A;",
        '  \\""" 는 끝이 아니다',
        "import demo.B;",
        '      """;',
        '  String line = "import demo.A;";',
        "}",
        "import demo.B;",
      ),
    ),
    [{ line: 17, first: 6, text: "import demo.B;" }],
  );
});
