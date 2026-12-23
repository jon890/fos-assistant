import assert from "node:assert/strict";
import { execFileSync } from "node:child_process";
import { existsSync, lstatSync, readFileSync } from "node:fs";
import { join, posix } from "node:path";
import test from "node:test";
import {
  anchorsOf,
  blankFences,
  normalizeHeading,
  QUOTED_SECTION_TARGET,
  sectionNames,
} from "./markdown.ts";

const REPO_ROOT = join(import.meta.dirname, "../../");

/** Markdown 링크와, 링크 바로 뒤에 붙은 절 이름 「…」 나 "…" 다. 코드가 문서를 가리키는 방향은 `doc-references.test.ts` 가 본다. */
const LINK =
  /\[[^\]]*\]\(([^)\s]+)\)(?:[`})]{0,2} ?(?:의)? ?(?:「([^」]+)」|"([^"]+)"))?/dg;

/** 링크가 아닌 저장소 경로(백틱으로 감쌌거나 그대로 적은 것)와 그 바로 뒤의 절 이름이다. */
const CODE_PATH =
  /(?<![\w/.-]|\]\()`?(docs\/features\/[^`\s()]+?\.md)`? ?(?:의)? ?(?:「([^」]+)」|"([^"]+)")/g;

export interface DocLink {
  /** 저장소 root 기준으로 푼 대상 경로다. 앵커는 뺐다. 같은 문서 안의 앵커면 그 문서 자신이다. */
  target: string;
  /** `#` 뒤의 앵커다. 퍼센트 인코딩은 풀었다. 없으면 빈다. */
  anchor?: string;
  section?: string;
  line: number;
}

/** 한 문서의 상대 링크를 찾는다. 코드 펜스와 백틱 안, 바깥 주소는 건너뛴다. 같은 문서 안의 앵커는 그 문서를 대상으로 둔다. */
export function findLinks(markdown: string, file: string): DocLink[] {
  const links: DocLink[] = [];
  blankFences(markdown).forEach((lineText, index) => {
    const prose = lineText.replace(/`[^`]*`/g, (code) =>
      " ".repeat(code.length),
    );
    for (const match of prose.matchAll(LINK)) {
      const hash = match[1].indexOf("#");
      const path = hash < 0 ? match[1] : match[1].slice(0, hash);
      const anchor =
        hash < 0 ? undefined : decodeAnchor(match[1].slice(hash + 1));
      if (/^[a-z][a-z0-9+.-]*:/i.test(path) || path.startsWith("<")) continue;
      if (path === "") {
        if (anchor) links.push({ target: file, anchor, line: index + 1 });
        continue;
      }
      const target = posix.normalize(
        posix.join(posix.dirname(file), decodeURI(path)),
      );
      // 절 이름은 백틱을 지우기 전 원문에서 읽는다. 절 이름 안의 `@` 같은 백틱 글을 잃지 않게 한다
      const quoted =
        match.indices?.[2] ??
        (QUOTED_SECTION_TARGET.test(target) ? match.indices?.[3] : undefined);
      const section =
        quoted === undefined ? undefined : lineText.slice(quoted[0], quoted[1]);
      links.push(
        anchor
          ? { target, anchor, section, line: index + 1 }
          : { target, section, line: index + 1 },
      );
    }
    // 링크 없이 백틱 경로 뒤에 적은 절 이름도 기능 README 와 flow.md 를 가리키면 읽는다. 절이 flow.md 로 옮겨 가도 남기 쉬운 꼴이다
    for (const match of lineText.matchAll(CODE_PATH)) {
      if (!QUOTED_SECTION_TARGET.test(match[1])) continue;
      links.push({
        target: match[1],
        section: match[2] ?? match[3],
        line: index + 1,
      });
    }
  });
  return links;
}

/** 앵커의 퍼센트 인코딩을 푼다. 잘못된 인코딩은 원문 그대로 두어 앵커가 없다고 보고되게 한다. */
function decodeAnchor(raw: string): string {
  try {
    return decodeURIComponent(raw);
  } catch {
    return raw;
  }
}

/** 추적하는 Markdown 과 아직 추적하지 않은 새 Markdown 이다. 심볼릭 링크(`CLAUDE.md`)는 뺀다. `-z` 라 한글 이름이 따옴표로 감싸이지 않는다. */
function markdownFiles(): string[] {
  return (
    execFileSync(
      "git",
      ["ls-files", "-z", "-co", "--exclude-standard", "*.md"],
      {
        cwd: REPO_ROOT,
        encoding: "utf8",
        maxBuffer: 64 * 1024 * 1024,
      },
    )
      .split("\0")
      .filter((file) => file !== "" && existsSync(join(REPO_ROOT, file)))
      // 이력 사본의 링크는 DB에서 읽는 원문의 문맥을 따른다.
      .filter((file) => !file.startsWith("playbook-history/"))
      .filter((file) => !lstatSync(join(REPO_ROOT, file)).isSymbolicLink())
  );
}

function read(path: string): string {
  return readFileSync(join(REPO_ROOT, path), "utf8");
}

/** ADR 은 「」 로 다른 결정의 문장을 인용한다. 절 이름이 아니라서 ADR 을 가리키는 참조의 「」 는 확인하지 않는다.
 * ADR 안의 참조는 절이 옮겨 다니는 기능 README 와 flow.md 를 가리킬 때만 확인한다. 다른 문서 뒤의 「」 는 그 문서의 문장 인용이 많다. */
function quotesClaims(target: string): boolean {
  return /(^|\/)adr\//.test(target);
}

/** Markdown 을 가리키는 링크 가운데 앵커가 그 문서의 헤딩이나 `<a id>` 에 없는 링크를 모은다. */
export function brokenAnchors<T extends DocLink>(
  links: T[],
  readDoc: (target: string) => string,
): T[] {
  const cache = new Map<string, Set<string>>();
  return links.filter((link) => {
    if (link.anchor === undefined || !link.target.endsWith(".md")) return false;
    let anchors = cache.get(link.target);
    if (!anchors) {
      anchors = anchorsOf(readDoc(link.target));
      cache.set(link.target, anchors);
    }
    return !anchors.has(link.anchor.toLowerCase());
  });
}

test("문서 링크의 #앵커가 대상 문서의 헤딩이나 <a id> 를 가리킨다", () => {
  const links = markdownFiles().flatMap((file) =>
    findLinks(read(file), file)
      .filter(
        (link) =>
          !link.target.startsWith("../") &&
          existsSync(join(REPO_ROOT, link.target)),
      )
      .map((link) => ({ ...link, file })),
  );
  const problems = brokenAnchors(links, read).map(
    (link) => `${link.file}:${link.line}  ${link.target}#${link.anchor}`,
  );
  assert.deepEqual(problems, []);
});

test("문서의 상대 링크가 가리키는 파일이 있고 「」 로 적은 절이 그 문서에 있다", () => {
  const problems: string[] = [];
  const headings = new Map<string, Set<string>>();
  for (const file of markdownFiles()) {
    for (const link of findLinks(read(file), file)) {
      const where = `${file}:${link.line}`;
      if (
        link.target.startsWith("../") ||
        !existsSync(join(REPO_ROOT, link.target))
      ) {
        problems.push(`${where}  ${link.target}`);
        continue;
      }
      if (
        link.section === undefined ||
        !link.target.endsWith(".md") ||
        quotesClaims(link.target) ||
        (quotesClaims(file) && !QUOTED_SECTION_TARGET.test(link.target))
      )
        continue;
      let set = headings.get(link.target);
      if (!set) {
        set = sectionNames(read(link.target));
        headings.set(link.target, set);
      }
      if (!set.has(normalizeHeading(link.section))) {
        problems.push(`${where}  ${link.target}  「${link.section}」`);
      }
    }
  }
  assert.deepEqual(problems, []);
});

test("링크는 그 문서 자리 기준으로 풀고 앵커는 따로 읽는다", () => {
  assert.deepEqual(
    findLinks(
      "[a](../adr/ADR-001-x.md#결정) 의 「결정」",
      "guide/backend/x.md",
    ),
    [
      {
        target: "guide/adr/ADR-001-x.md",
        anchor: "결정",
        section: "결정",
        line: 1,
      },
    ],
  );
});

test("링크의 앵커가 대상 문서에 없는 헤딩을 가리키면 찾아낸다", () => {
  const target = "## 결정\n\n### 옛 이름 `fos-ctx` 와 (Hermes) 호출!\n";
  assert.deepEqual(
    brokenAnchors(
      [{ target: "a.md", anchor: "지운-절", line: 3 }],
      () => target,
    ),
    [{ target: "a.md", anchor: "지운-절", line: 3 }],
  );
  assert.deepEqual(
    brokenAnchors(
      [{ target: "a.md", anchor: "옛-이름-fos-ctx-와-hermes-호출", line: 3 }],
      () => target,
    ),
    [],
  );
});

test("한글 헤딩을 GitHub 처럼 앵커로 바꾸고 같은 헤딩에는 번호를 붙인다", () => {
  const markdown =
    '# JPA 생성 시각\n## 2. 결정: 대체된 부분\n## 결정\n## 결정\n<a id="Keep"></a>\n```\n## 코드 안\n```\n';
  assert.deepEqual(
    [...anchorsOf(markdown)],
    ["jpa-생성-시각", "2-결정-대체된-부분", "결정", "결정-1", "keep"],
  );
});

test("같은 문서 안의 앵커와 퍼센트 인코딩한 앵커도 읽는다", () => {
  assert.deepEqual(
    findLinks("[a](#%EA%B2%B0%EC%A0%95) [b](b.md#%ZZ)", "docs/x.md"),
    [
      { target: "docs/x.md", anchor: "결정", line: 1 },
      { target: "docs/b.md", anchor: "%ZZ", section: undefined, line: 1 },
    ],
  );
});

test("기능 README 와 flow.md 뒤의 큰따옴표 절 이름도 읽고 다른 문서 뒤의 큰따옴표는 절로 읽지 않는다", () => {
  assert.deepEqual(
    findLinks(
      '[a](../chat/flow.md) 의 "지난 `@` 맡김" 과 [b](../../../adr/ADR-001-x.md) 의 "인용한 문장"',
      "docs/features/agent/x/spec.md",
    ),
    [
      {
        target: "docs/features/agent/chat/flow.md",
        section: "지난 `@` 맡김",
        line: 1,
      },
      { target: "docs/adr/ADR-001-x.md", section: undefined, line: 1 },
    ],
  );
});

test("링크 없이 적은 기능 문서 경로 뒤의 절 이름도 백틱과 상관없이 읽는다", () => {
  assert.deepEqual(
    findLinks(
      '`docs/features/chat/chat/flow.md` 의 "중지", docs/features/chat/chat/README.md 「요구」, `docs/adr/INDEX.md` 의 「규칙」',
      "docs/features/agent/x/design.md",
    ),
    [
      { target: "docs/features/chat/chat/flow.md", section: "중지", line: 1 },
      { target: "docs/features/chat/chat/README.md", section: "요구", line: 1 },
    ],
  );
});

test("헤딩과 굵은 항목 이름을 절로 읽는다", () => {
  assert.deepEqual(
    [...sectionNames("## 결정\n\n- **감당할 것**: 글\n**대안 기각.** 글\n")],
    ["결정", "감당할 것", "대안 기각"],
  );
});

test("백틱 안과 코드 펜스 안, 바깥 주소는 건너뛴다", () => {
  const markdown =
    "`[a](no.md)`\n```\n[b](no.md)\n```\n[c](https://example.com#절)";
  assert.deepEqual(findLinks(markdown, "README.md"), []);
});
