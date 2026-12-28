import { expect, test } from "bun:test";
import {
  existsSync,
  lstatSync,
  readdirSync,
  readFileSync,
  realpathSync,
} from "node:fs";
import { join, relative, resolve } from "node:path";

const pluginRoot = join(import.meta.dir, "..");
const connector = JSON.parse(
  readFileSync(join(pluginRoot, "assistant.json"), "utf8"),
);
const plugin = JSON.parse(
  readFileSync(join(pluginRoot, ".claude-plugin", "plugin.json"), "utf8"),
);

// 대시보드 plugin 이 manifest 를 읽을 때 거는 규칙을 옮겨 둔다. 어기면 이 플러그인이 카탈로그에서 통째로 빠진다.
// 원본: hermes/plugins/dashboard-profile-api 의 connector_agent_skills.py(`_plugin_and_agent_skills`),
// connector_skills.py(`_connector_skills`, `_skill_name`), connector_schema.py(상한), common.py(`SKILL_NAME_RE`),
// sandbox.py(`SANDBOX_ALLOWED_ENV`). 그쪽 규칙이 바뀌면 여기도 고친다.
// `CAREER_BACKEND_*` 두 이름은 그쪽 허용 목록에서 뺄 때까지 남아 있다.
const SANDBOX_ALLOWED_ENV = new Set([
  "CAREER_BACKEND_TOKEN_FILE",
  "CLAUDE_PLUGIN_ROOT",
  "CAREER_EVIDENCE_DIR",
  "CAREER_WORKSPACE_ROOT",
  "CAREER_DART_API_KEY_FILE",
  "CAREER_BACKEND_URL",
]);
const SKILL_NAME_RE = /^[a-z0-9][a-z0-9._-]{0,63}$/;
const SKILL_PARTS = ["references", "templates"];
const MAX_FILES = 20;
const MAX_CHARS = 100_000;
const SECRET_FRONT_MATTER =
  /^(required_environment_variables|required_credential_files|setup|prerequisites):/m;

function frontMatter(text: string): string {
  const end = text.indexOf("\n---\n", 4);
  if (!text.startsWith("---\n") || end < 0)
    throw new Error("앞머리가 없거나 닫히지 않는다");
  return text.slice(4, end);
}

function skillNameOf(directory: string): string {
  return (
    frontMatter(readFileSync(join(directory, "SKILL.md"), "utf8")).match(
      /^name: (.+)$/m,
    )?.[1] ?? directory.split("/").pop()!
  );
}

function skillDirectories(root: string): string[] {
  return readdirSync(root, { withFileTypes: true })
    .filter(
      (entry) =>
        entry.isDirectory() && existsSync(join(root, entry.name, "SKILL.md")),
    )
    .map((entry) => join(root, entry.name));
}

function walk(directory: string): string[] {
  return readdirSync(directory, { withFileTypes: true }).flatMap((entry) => {
    const path = join(directory, entry.name);
    return entry.isDirectory() ? walk(path) : [path];
  });
}

const agentSkills = connector.agent_skills as {
  path: string;
  sandbox_env?: Record<string, string[]>;
};
const agentRoot = resolve(pluginRoot, agentSkills.path);
const agentSkillDirs = skillDirectories(agentRoot);
const agentSkillNames = agentSkillDirs.map(skillNameOf);

test("agent_skills 는 path 와 sandbox_env 만 받고 path 는 plugin 안의 링크 없는 디렉터리다", () => {
  expect(
    Object.keys(agentSkills).filter(
      (key) => key !== "path" && key !== "sandbox_env",
    ),
  ).toEqual([]);
  expect(typeof agentSkills.path).toBe("string");
  expect(agentRoot).toBe(join(pluginRoot, "agent-skills"));
  expect(relative(pluginRoot, agentRoot).startsWith("..")).toBe(false);
  expect(lstatSync(agentRoot).isDirectory()).toBe(true);
  expect(realpathSync(agentRoot)).toBe(
    realpathSync(pluginRoot) + "/" + relative(pluginRoot, agentRoot),
  );
});

test("에이전트용 스킬 파일은 링크가 없고, 복사되는 파일이 상한 안이며, 앞머리가 비밀값을 요청하지 않는다", () => {
  for (const directory of agentSkillDirs) {
    for (const file of walk(directory))
      expect(lstatSync(file).isSymbolicLink(), file).toBe(false);
    const copied = [
      join(directory, "SKILL.md"),
      ...SKILL_PARTS.flatMap((part) =>
        existsSync(join(directory, part)) ? walk(join(directory, part)) : [],
      ),
    ];
    expect(copied.length, directory).toBeLessThanOrEqual(MAX_FILES);
    for (const file of copied)
      expect(readFileSync(file, "utf8").length, file).toBeLessThanOrEqual(
        MAX_CHARS,
      );
    expect(
      SECRET_FRONT_MATTER.test(
        frontMatter(readFileSync(join(directory, "SKILL.md"), "utf8")),
      ),
      directory,
    ).toBe(false);
  }
});

test("에이전트용 스킬 이름은 경로로 쓸 수 있고 서로, 그리고 plugin.json 스킬과 겹치지 않는다", () => {
  const pluginSkillNames = (plugin.skills as string[]).flatMap((path) =>
    skillDirectories(resolve(pluginRoot, path)).map(skillNameOf),
  );
  for (const name of agentSkillNames)
    expect(SKILL_NAME_RE.test(name) && !name.includes(".."), name).toBe(true);
  expect(new Set(agentSkillNames).size).toBe(agentSkillNames.length);
  expect(
    agentSkillNames.filter((name) => pluginSkillNames.includes(name)),
  ).toEqual([]);
});

test("sandbox_env 는 있는 에이전트용 스킬만 가리키고, 값은 실행 공간 정책이 받는 env 이름의 중복 없는 목록이다", () => {
  for (const [name, names] of Object.entries(agentSkills.sandbox_env ?? {})) {
    expect(agentSkillNames, name).toContain(name);
    expect(Array.isArray(names) && names.length > 0, name).toBe(true);
    expect(new Set(names).size, name).toBe(names.length);
    for (const env of names)
      expect(SANDBOX_ALLOWED_ENV.has(env), `${name}: ${env}`).toBe(true);
  }
});

test("실행기를 부르는 스킬은 sandbox_env 로 CLAUDE_PLUGIN_ROOT 하나만 요구한다", () => {
  // 요구하지 않으면 셸 조건을 보지 않고 늘 설치돼, 셸이 없는 에이전트에서도 돌 수 없는 스킬이 보인다.
  // 작업 폴더는 기본 자리(`/workspace/career`)를 쓰므로 더 요구하지 않는다(커리어 근거 설계 REQ9).
  for (const directory of agentSkillDirs) {
    if (
      !readFileSync(join(directory, "SKILL.md"), "utf8").includes(
        "${CLAUDE_PLUGIN_ROOT}",
      )
    )
      continue;
    const name = skillNameOf(directory);
    expect(agentSkills.sandbox_env?.[name], name).toEqual([
      "CLAUDE_PLUGIN_ROOT",
    ]);
  }
  for (const [name, names] of Object.entries(agentSkills.sandbox_env ?? {}))
    expect(names, name).toEqual(["CLAUDE_PLUGIN_ROOT"]);
});

/**
 * 특정 사용자의 근거 저장소와 지운 근거 설정을 막는 패턴이다. 근거는 그 사용자가 대화로 준 문서만 쓴다(커리어 근거 스펙 REQ3).
 * 예시가 필요하면 가상의 일반 예시로 쓴다.
 */
const USER_SPECIFIC_PATTERNS = [
  /fos-study/i,
  /CAREER_EVIDENCE_DIR/,
  /check-sources/,
];

function userSpecificHits(text: string): string[] {
  return USER_SPECIFIC_PATTERNS.filter((pattern) => pattern.test(text)).map(
    String,
  );
}

test("특정 사용자 전제 검사는 옛 근거 저장소와 지운 근거 설정을 잡는다", () => {
  for (const text of [
    "근거는 fos-study 저장소에 있다.",
    "`CAREER_EVIDENCE_DIR` 를 본다.",
    "<CAREER_LOCAL> package check-sources",
  ])
    expect(userSpecificHits(text), text).not.toEqual([]);
  expect(userSpecificHits("근거는 `<evidenceDir>/index.md` 에 있다.")).toEqual(
    [],
  );
});

test("비서용 스킬에는 특정 사용자의 근거 자리와 지운 근거 설정이 없다", () => {
  for (const directory of agentSkillDirs)
    for (const file of walk(directory))
      expect(userSpecificHits(readFileSync(file, "utf8")), file).toEqual([]);
});

test("비서용 스킬과 그 sandbox_env 는 커리어 Backend 의 주소와 token 을 요구하지 않는다", () => {
  // 공고·공부 추천과 면접 연습은 작업 폴더의 SQLite 를 쓴다. Backend 값을 요구하면 그 값을 내린 뒤 스킬이 빠진다.
  for (const names of Object.values(agentSkills.sandbox_env ?? {})) {
    expect(names.filter((name) => name.startsWith("CAREER_BACKEND"))).toEqual(
      [],
    );
  }
  for (const directory of agentSkillDirs) {
    const files = (readdirSync(directory, { recursive: true }) as string[])
      .map((name) => join(directory, name))
      .filter((file) => file.endsWith(".md"));
    for (const file of files) {
      expect({
        file,
        hit: /CAREER_BACKEND_/.test(readFileSync(file, "utf8")),
      }).toEqual({ file, hit: false });
    }
  }
});

test("노트북 전용 스킬 디렉터리가 없다", () => {
  // 스킬은 모두 `agent-skills/` 가 원본이다. `skills/` 가 다시 생기면 노트북에서만 도는 스킬이 따로 생긴 것이다.
  expect(existsSync(join(pluginRoot, "skills"))).toBe(false);
});

// 지운 MCP 도구다. 스킬이 이 이름을 적으면 에이전트가 없는 도구를 찾다 멈춘다.
const REMOVED_TOOLS = [
  "list_context_documents",
  "get_context_document",
  "save_context_document",
  "list_profile_documents",
  "get_profile_document",
  "save_profile_document",
  "list_usage_snapshots",
  "get_interview_questions",
  "list_personal_questions",
  "save_interview_attempt",
  "save_personal_question",
  "get_study_candidates",
  "save_study_recommendation",
  "list_study_candidates",
  "list_study_recommendations",
  "get_position_research_constraints",
  "check_position_exclusions",
];

test("비서용 스킬은 지운 MCP 도구와 지운 대화용 스킬을 가리키지 않고, 적은 MCP 도구는 선언에 있다", () => {
  for (const directory of agentSkillDirs) {
    for (const file of walk(directory)) {
      const text = readFileSync(file, "utf8");
      for (const tool of REMOVED_TOOLS)
        expect({ file, tool, hit: text.includes(tool) }).toEqual({
          file,
          tool,
          hit: false,
        });
      expect({
        file,
        hit: /대화용|`study-topic-recommender`/.test(text),
      }).toEqual({ file, hit: false });
      const mentioned = text.match(/`((?:check|get|update)_[a-z_]+)`/g) ?? [];
      for (const name of mentioned)
        expect(Object.keys(connector.tools), file).toContain(name.slice(1, -1));
    }
  }
});

test("경력 근거 스킬은 함께 쓰기로 선언한 GitHub의 읽기 도구만 가리킨다", () => {
  const githubRoot = join(pluginRoot, "../github");
  const github = JSON.parse(
    readFileSync(join(githubRoot, "assistant.json"), "utf8"),
  );
  const { mcpServers } = JSON.parse(
    readFileSync(join(githubRoot, ".mcp.json"), "utf8"),
  );
  const evidence = readFileSync(
    join(pluginRoot, "agent-skills/career-evidence/SKILL.md"),
    "utf8",
  );
  expect(connector.companions.map(({ id }: { id: string }) => id)).toContain(
    github.id,
  );
  const tools = [...evidence.matchAll(/`mcp__([^_]+)__([a-z_]+)`/g)];
  expect(tools).not.toHaveLength(0);
  for (const [, server, tool] of tools) {
    expect(Object.keys(mcpServers)).toContain(server);
    expect(github.tools[tool]?.risk, tool).toBe("READ");
  }
});

test("맥락 문서를 쓰는 비서용 스킬은 기억에서 읽고, 같은 제목이 둘 이상이면 멈춘다", () => {
  const titles: Record<string, string[]> = {
    "position-recommender": ["커리어: 역할 선호", "커리어: 지원 상태"],
    "study-collection": ["커리어: 학습 관심사"],
    "interview-practice": ["커리어: 현재 경력", "커리어: 지원 상태"],
    "career-connector": [
      "커리어: 현재 경력",
      "커리어: 역할 선호",
      "커리어: 지원 상태",
      "커리어: 학습 관심사",
    ],
    "application-package-writer": [
      "커리어: 현재 경력",
      "커리어: 역할 선호",
      "커리어: 지원 상태",
    ],
    "resume-preparer": ["커리어: 현재 경력", "커리어: 역할 선호"],
    "interview-question-prep": ["커리어: 현재 경력", "커리어: 지원 상태"],
    // 맥락 문서를 직접 읽지 않는다. 원고와 근거, 다른 스킬의 기준 문서만 읽는다.
    "resume-review": [],
    "career-evidence": [
      "커리어: 현재 경력",
      "커리어: 역할 선호",
      "커리어: 지원 상태",
    ],
  };
  expect(Object.keys(titles).sort()).toEqual([...agentSkillNames].sort());
  for (const [name, expected] of Object.entries(titles)) {
    if (expected.length === 0) continue;
    const skill = readFileSync(join(agentRoot, name, "SKILL.md"), "utf8");
    for (const title of expected)
      expect(skill, `${name}: ${title}`).toContain(`「${title}」`);
    expect(skill, name).toContain("memory_search");
    expect(skill, name).toContain("memory_read");
    expect(skill, name).toContain("같은 제목의 기억이 둘 이상이면");
    // 실측(2026-11-23): 맥락 문서가 없자 비서가 제목이 다른 기억으로 대신했다.
    expect(skill, name).toContain("제목이 정확히 같은 기억만 맥락 문서다.");
  }
});

test("지금의 직업과 회사를 다루는 스킬은 프로필 구역을 따르고, 시작 단계는 직업과 회사를 프로필에 쓴다", () => {
  // 사용자 프로필 스펙 REQ12: 지금의 직업과 회사는 프로필이 원본이다
  for (const name of [
    "career-evidence",
    "career-connector",
    "application-package-writer",
    "resume-preparer",
    "interview-practice",
    "interview-question-prep",
  ]) {
    const skill = readFileSync(join(agentRoot, name, "SKILL.md"), "utf8");
    expect(skill, name).toContain("`# 이 사람의 프로필` 구역");
  }
  const evidence = readFileSync(
    join(agentRoot, "career-evidence", "SKILL.md"),
    "utf8",
  );
  expect(evidence).toContain("`user_profile_update` 의 `work` 로 바로 쓰고");
  expect(evidence).toContain(
    "옛 회사는 「커리어: 현재 경력」 에 경력 이력으로 남긴다",
  );
});

test("필요한 정보가 없으면 실행기를 부르지 않고, 정보를 만드는 스킬을 안내한다", () => {
  const connector = readFileSync(
    join(agentRoot, "career-connector", "SKILL.md"),
    "utf8",
  );
  expect(connector).toContain("## 맥락 문서 읽고 고치기");
  const guides: Record<string, string> = {
    "interview-practice": "`career-evidence` 스킬의 「시작 단계」",
    "application-package-writer": "`career-evidence` 스킬의 「시작 단계」",
    "resume-preparer": "`career-evidence` 스킬의 「시작 단계」",
    "study-collection": "`career-connector` 스킬의 「맥락 문서 읽고 고치기」",
    "interview-question-prep":
      "`career-connector` 스킬의 「맥락 문서 읽고 고치기」",
  };
  for (const [name, guide] of Object.entries(guides)) {
    const skill = readFileSync(join(agentRoot, name, "SKILL.md"), "utf8");
    const line = skill
      .split("\n")
      .find((text) => text.includes("없으면 실행기를 부르지 않"));
    expect(line, name).toContain(guide);
    expect(line, name).toContain("끝낸다");
  }
});

test("공고 추천에서 저장을 고르면 역할 선호를 기억에 먼저 남기고, 남기지 못하면 저장했다고 하지 않는다", () => {
  const skill = readFileSync(
    join(agentRoot, "position-recommender", "SKILL.md"),
    "utf8",
  );
  const start = skill.indexOf("## 시작 전: 맥락 문서");
  const prepare = skill.slice(start, skill.indexOf("\n## ", start + 1));
  // 작업 폴더 파일만 쓰고 기억에 남겼다고 답한 실패(2026-12-24)를 막는다.
  const remember = prepare.indexOf("`memory_remember`");
  expect(remember).toBeGreaterThan(-1);
  expect(remember).toBeLessThan(prepare.indexOf("inputs/position-XXXXXX"));
  expect(prepare).toContain("파일에 쓴 것은 기억에 저장한 것이 아니다");
  // 옛 본문을 그대로 다시 저장하면 도구가 이미 안다고 답해, 바꾼 기준이 빠졌는데도 저장했다고 알린다.
  expect(prepare).toContain(
    "기존 본문에 그 변경을 반영한 전체 본문을 준비한다",
  );
  expect(prepare).toContain("저장을 고르지 않았으면 기억에 남기지 않고");
  expect(prepare).toContain("`status=similar_found`");
  expect(prepare).toContain("`status=profile_field`");
  const answer = skill.slice(skill.indexOf("## 최종 답변"));
  expect(answer).toContain("역할 선호를 저장하지 못했다");
});

test("맡은 일과 예약 작업의 공고 추천은 역할 선호를 질문 카드의 save 선택지로 묻고 저장 결과 줄대로만 알린다", () => {
  const skill = readFileSync(
    join(agentRoot, "position-recommender", "SKILL.md"),
    "utf8",
  );
  // 예약 작업이 맡긴 일은 기억 쓰기 도구를 쓰지 못해, 저장을 골라도 남지 않았다(2026-12-25).
  expect(skill).toContain("`ask_user` 의 저장 선택지에 `save` 를 준다");
  expect(skill).toContain(
    "`title` 은 「커리어: 역할 선호」, `content` 는 위에서 준비한 전체 본문이다",
  );
  expect(skill).toContain("「저장 결과」 줄이 온다. 그 줄대로만");
});

test("맥락 문서를 남기는 스킬은 기억 도구 결과로 저장됐는지 확인한 뒤 알린다", () => {
  for (const name of ["career-evidence", "career-connector"]) {
    const skill = readFileSync(join(agentRoot, name, "SKILL.md"), "utf8");
    expect(skill, name).toContain(
      "도구 결과가 새로 기억했거나 고쳤거나 이미 같은 내용이 있다고 할 때만 저장했다고 알린다",
    );
    expect(skill, name).not.toContain("바로 저장되지 않고 제안으로 남으면");
  }
});

test("공고 추천은 역할 선호 기억이 없어도 요청 조건을 쓰고 부족한 조건만 질문 카드로 묻는다", () => {
  const skill = readFileSync(
    join(agentRoot, "position-recommender", "SKILL.md"),
    "utf8",
  );
  expect(skill).toContain(
    "`ask_user` 로 질문 카드를 올리고 같은 일에서 답을 받아 계속한다",
  );
  expect(skill).toContain(
    "이번 조회에서만 쓰는 조건이나 가정을 기억으로 저장하지 않는다",
  );
  expect(skill).toContain("## 일회성 공개 조회");
  expect(skill).toContain(
    "`web_search` 와 `web_extract` 로 현재 열린 공고와 공개된 회사 정보를 확인한다",
  );
  expect(skill).toContain(
    "이 조회는 개인 맞춤 추천의 `collect`·리포트 생성·정책 저장을 하지 않는다",
  );
  expect(skill).toContain(
    "개인 맞춤 추천이 실패해 이 조회로 이어 갈 때는 추천 리포트를 만든 것처럼 말하지 않는다",
  );
  expect(skill).toContain(
    "`web_search` 를 쓸 수 없으면 이미 아는 공개 채용 사이트나 사용자가 준 주소를 다른 읽기 도구(브라우저 등)로 열어 확인한다",
  );
});

test("공고 추천 스킬은 기준을 입력 폴더의 파일로 넘기고, 이번에 바꾼 조건은 기준 전체로 합친다", () => {
  // 커리어 문서의 종류 스펙 REQ6, REQ9
  const read = (path: string) => readFileSync(join(agentRoot, path), "utf8");
  const skill = read("position-recommender/SKILL.md");
  for (const text of [
    "/inputs/position-XXXXXX",
    "position collect --preferences ",
    "position collect --run-basis ",
    "--preferences-fingerprint",
    "fingerprint: true",
    "--preferences-missing",
    "저장하면 다음 날부터 이어 쓴다",
    "분석한 모델과 날짜",
    "--application-state",
    "기억이 없고 이번 요청의 조건만 있을 때도 여기에 든다",
    "모호하면 넓히는 쪽으로 적는다",
    "이 글에 적어도 풀리지 않는다",
    "「이번 기준」 줄",
    "HTML 에는 그 줄도 넣지 않는다",
    "분석 기준을 정한 적이 없어 이번에는 공고 5건과 회사 5곳까지 봤어요",
  ])
    expect(skill).toContain(text);
  for (const kind of ["직무", "지역과 통근", "회사", "제외"])
    expect(skill).toContain(`\n| ${kind} | `);
  // 옛 자리에 쓰라는 지시가 남으면 기준을 넘기지 않은 채 빈 기준으로 돈다.
  expect(skill).not.toContain("context/position-preferences.md");
  expect(skill).not.toContain("context/application-state.md");

  const judgment = read("position-recommender/references/judgment.md");
  expect(judgment).toContain("모든 조건을 함께 만족하는 공고");
  expect(judgment).toContain(
    "공고에 정보가 없어 확인하지 못한 조건은 `hold` 의 까닭이 아니다",
  );
  const failures = read("position-recommender/references/failures.md");
  expect(failures).toContain("저장된 분석 정책의 형식이 깨졌다");
  expect(failures).toContain('"schemaVersion":4');
  expect(failures).not.toContain("유효 기간 공고 30일");
  expect(read("career-connector/SKILL.md")).toContain(
    "공고 추천은 `context/` 를 쓰지 않고",
  );
});

test("근거 스킬은 근거 폴더, 받기, 새 버전, 링크 다시 받기, 필요한 정보 표, 시작 단계를 갖고 네 스킬이 그 표를 읽는다", () => {
  // 커리어 근거 스펙 REQ1, REQ4, REQ5, DECISION28, DECISION33
  const skill = readFileSync(
    join(agentRoot, "career-evidence", "SKILL.md"),
    "utf8",
  );
  const sections = [...skill.matchAll(/^## (.+)$/gm)].map((match) => match[1]);
  for (const section of [
    "근거 폴더",
    "근거 받기",
    "근거 목록 보이기",
    "새 버전",
    "근거 지우기",
    "링크 근거 다시 받기",
    "청한 일에 필요한 정보",
    "시작 단계",
  ])
    expect(sections, section).toContain(section);
  expect(skill).toContain("<CAREER_LOCAL> evidence extract --input");
  expect(skill).toContain("<CAREER_LOCAL> workspace paths --json");
  expect(skill).toContain("previous/");
  expect(skill).toContain("index.md");
  expect(skill).toContain("마지막으로 받은 날");
  expect(skill).toContain("예전 설정의 근거 자리");
  expect(skill).toContain("memory_remember");
  expect(skill).toContain("position configure-companies");
  // 면접 연습은 지원 상태가 없으면 시작 단계로 안내한다. 시작 단계가 그 문서를 만들지 못하면 안내를 따라도 다시 멈춘다.
  const start = skill.slice(
    skill.indexOf("## 시작 단계"),
    skill.indexOf("\n## ", skill.indexOf("## 시작 단계") + 1),
  );
  const needs = skill.slice(
    skill.indexOf("## 청한 일에 필요한 정보"),
    skill.indexOf("## 시작 단계"),
  );
  for (const title of [...needs.matchAll(/「(커리어: [^」]+)」/g)].map(
    (match) => match[1]!,
  ))
    expect(start, `시작 단계가 「${title}」 초안을 만든다`).toMatch(
      new RegExp(`초안\\([^)]*「${title}」`),
    );
  const evidenceHelp = runLocal(["evidence"]);
  expect(evidenceHelp).toContain("evidence extract --input");
  for (const name of [
    "application-package-writer",
    "resume-preparer",
    "position-recommender",
    "interview-practice",
  ]) {
    const text = readFileSync(join(agentRoot, name, "SKILL.md"), "utf8");
    expect(text, name).toContain(
      "`skill_view` 로 `career-evidence` 스킬을 읽고, 그 「청한 일에 필요한 정보」 표에서",
    );
  }
  for (const name of ["application-package-writer", "resume-preparer"])
    expect(
      readFileSync(join(agentRoot, name, "SKILL.md"), "utf8"),
      name,
    ).toContain("「링크 근거 다시 받기」");
});

test("GitHub 을 쓰는 요청은 연결 확인 도구를 먼저 부르고 연결이 없으면 읽기 도구로 대화의 연결 카드를 띄운다", () => {
  // 실측(2026-11-30): GitHub token 이 들어가지 않은 연결에서 비서가 career 도구를 하나도 부르지 않고 「GitHub 연결을 사용할 수 없다」 고만 답했다.
  const connector = readFileSync(
    join(agentRoot, "career-connector", "SKILL.md"),
    "utf8",
  );
  const section =
    connector.split("## GitHub 연결 확인")[1]?.split("\n## ")[0] ?? "";
  expect(section).toContain("`check_connection`");
  // 실측(2026-11-30) 회귀: 도구를 부르지 않고 연결을 쓸 수 없다고만 답하지 않는다
  expect(section).toContain(
    "도구를 부르지 않고 GitHub 연결을 쓸 수 없다고 답하지 않는다",
  );
  // 연결이 없으면 읽기 도구가 넘기기를 내야 대화에 연결 카드가 뜬다. 연결 확인 도구는 성공 결과라 카드가 뜨지 않는다
  expect(section).toContain("`get_github_profile`");
  expect(section).toContain("token 을 대화에 써 달라고 하지 않는다.");
});

test("LinkedIn 반영은 저장을 넘기기 카드로 넘기지 않고 선택 카드로 묻고, 맡겨져 돌면 ask_user 질문 카드로 묻는다", () => {
  // 실측(2026-12-05): 맡긴 지시의 「승인 카드로 요청」 을 따라 커리어 담당이 헤드라인 「저장」 을 handoff_required 로 넘겼다.
  const connector = readFileSync(
    join(agentRoot, "career-connector", "SKILL.md"),
    "utf8",
  );
  const section =
    connector.split("## LinkedIn 프로필 반영")[1]?.split("\n## ")[0] ?? "";
  expect(section).toContain("「저장」 에 `handoff_required` 를 쓰지 않는다.");
  // 맡은 실행은 결과 글에 묻지 않고 ask_user 로 묻는다(docs/features/agent/delegated-ask). 결과 끝에 남기면 맡긴 에이전트가 다시 묻느라 두 번 기다린다.
  expect(section).toContain("다른 확인 방법이 적혀 있어도 이 순서를 따른다");
  expect(section).toContain("`ask_user`");
  expect(section).toContain("답을 받기 전에는 「저장」 을 누르지 않는다");
  expect(section).toContain("승인 카드나 넘기기 카드를 띄워 대신하지 않는다");
});

/** `career-connector` 의 LinkedIn 절에서 `### 제목` 아래 글만 꺼낸다. */
function linkedinPart(title: string): string {
  const connector = readFileSync(
    join(agentRoot, "career-connector", "SKILL.md"),
    "utf8",
  );
  const section =
    connector.split("## LinkedIn 프로필 반영")[1]?.split("\n## ")[0] ?? "";
  const part = section.split(`### ${title}\n`)[1]?.split("\n### ")[0];
  expect(part, title).toBeDefined();
  return part!;
}

test("LinkedIn 반영은 모든 절의 표를 보이고 한 번만 묻고, 절 사이에는 묻지 않는다", () => {
  // 사용자 결정(2026-12-26): 절마다 물으면 다섯 절에 다섯 번 답해야 했다.
  const confirm = linkedinPart("한 번 확인받기");
  expect(confirm).toContain("모든 절의 변경 전후 표를 한 번에 보인다");
  expect(confirm).toContain("「모두 저장」 과 「그만」");
  expect(confirm).toContain("절 사이에는 묻지 않는다");
  expect(confirm).toContain("아무것도 저장하지 않는다");
  expect(confirm).toContain("승인을 받은 뒤에 고쳐도 같다");
  expect(confirm).toContain("표에 없던 값과 새로 지은 글은 넣지 않는다");
  const save = linkedinPart("절마다 넣기");
  expect(save).not.toContain("<question");
  expect(save).not.toContain("ask_user");
  expect(save).not.toContain("저장 확인 대기");
});

test("LinkedIn 반영은 저장 직전에 화면 값을 표와 대조하고, 다르면 저장하지 않고 멈춘다", () => {
  const save = linkedinPart("절마다 넣기");
  const compare = save.indexOf("저장하기 직전에 편집 화면을");
  const press = save.indexOf("「저장」 하나만 담아");
  expect(compare).toBeGreaterThan(-1);
  expect(press).toBeGreaterThan(compare);
  expect(save).toContain("하나라도 다르면 「저장」 을 누르지 않고 멈춘다");
  expect(save).toContain("표를 만든 뒤 사이트의 값이 바뀌었으면 멈춘다");
  const stop = linkedinPart("멈추기");
  expect(stop).toContain("넣은 절, 멈춘 절과 까닭");
  expect(stop).toContain("남은 절을 알린다");
  expect(stop).toContain("스스로 다시 시작하지 않는다");
});

test("LinkedIn 반영을 이어 받으면 승인받은 표를 다시 묻지 않고 저장된 절을 두 번 넣지 않는다", () => {
  const resume = linkedinPart("이어서 맡겨질 때");
  expect(resume).toContain("표를 다시 보이거나 묻지 않는다");
  expect(resume).toContain("「넣음」 인 절은 다시 넣지 않는다");
  expect(resume).toContain("「저장 중」 인 절은 저장됐는지 모르는 것이다");
  // 맡겨져 돌 때 결과 글은 질문 카드에 보이지 않는다. 표를 줄이면 사용자가 보지 못한 글을 승인하게 된다.
  const ask = linkedinPart("맡겨져 돌 때 묻기");
  expect(ask).toContain("줄이거나 앞부분만 적지 않는다");
  expect(ask).toContain("결과 글에 표 전체와 질문");
});

test("LinkedIn 반영 중 로그인 화면이 나오면 승인을 남긴 채 사용자에게 넘기고, 마치면 다시 묻지 않고 잇는다", () => {
  // 사용자 결정(2026-12-26): 로그인만 하고 왔는데 같은 표를 또 물으면 처음 한 번만 확인받는 것이 아니다.
  expect(linkedinPart("읽고 표 보이기")).toContain("「로그인하고 이어 가기」");
  const login = linkedinPart("로그인하고 이어 가기");
  expect(login).toContain("승인 상태도 바꾸지 않는다");
  expect(login).toContain("표를 다시 보이거나 묻지 않는다");
  expect(login).toContain("다른 계정이면 멈춘다");
  // 사람이 고친 값은 덮거나 버리지 않는다. 편집 주소의 이름은 다른 계정으로 로그인해도 그대로라 확인이 되지 않는다.
  expect(login).toContain("덮거나 버리지 않고 멈춘다");
  expect(login).toContain("지금 로그인한 계정의 확인으로 쓰지 않는다");
  expect(login).toContain(
    "넣던 절이 「대기」 면 편집 화면을 새로 열어 「절마다 넣기」 1번부터 한다",
  );
  expect(login).toContain("「저장 중」 이면 저장됐을 수 있으므로 채우지 않고");
  // 사이트가 막은 화면은 사람이 풀 일이 아니다. 같은 계정으로 되풀이해 열지 않는다.
  expect(login).toContain("LinkedIn 을 다시 열지 않는다");
});

test("LinkedIn 반영이 멈춘 뒤에는 표와 사이트의 값이 모두 그대로일 때만 다시 묻지 않는다", () => {
  const resume = linkedinPart("멈춘 뒤 이어 가기");
  expect(resume).toContain("사용자가 이어 달라고 했을 때만 한다");
  expect(resume).toContain("모두 표의 변경 전 값 그대로면");
  expect(resume).toContain("하나라도 다르거나");
  expect(resume).toContain("앞의 승인을 쓰지 않는다");
  // 보이지 않은 절과 승인 전에 멈춘 표가 「승인함」 이 되면 보지 못한 글을 저장하게 된다.
  expect(resume).toContain("「아직 안 보임」 인 절은 승인받은 적이 없으므로");
  expect(linkedinPart("멈추기")).toContain(
    "승인 상태가 「승인함」 이었을 때만",
  );
  // 「그만」 은 승인을 받은 적이 없는 것이라 「멈춤」 과 섞이면 묻지 않고 저장하게 된다.
  expect(linkedinPart("한 번 확인받기")).toContain(
    "「그만」 을 고르면 승인 상태를 「그만둠」 으로 적고",
  );
  expect(linkedinPart("이어서 맡겨질 때")).toContain("「그만둠」 이거나");
});

test("LinkedIn 표를 만든 프로필이 아니면 앞의 승인으로 저장하지 않는다", () => {
  // 새 프로젝트는 "그 이름이 없으면" 만 보아 다른 계정에서도 조건을 만족한다. 주소를 보지 않으면 승인하지 않은 프로필에 저장된다.
  expect(linkedinPart("한 번 확인받기")).toContain("본인 프로필 주소");
  const same = linkedinPart("같은 프로필인지 보기");
  expect(same).toContain("승인은 그 프로필에만 쓴다");
  expect(same).toContain("파일에 주소가 없거나");
  expect(same).toContain("아무것도 넣지 않고 멈춘다");
  for (const part of [
    "절마다 넣기",
    "로그인하고 이어 가기",
    "멈춘 뒤 이어 가기",
  ])
    expect(linkedinPart(part), part).toContain("「같은 프로필인지 보기」");
});

test("LinkedIn 표를 결과 글로 넘길 때 서버 상한보다 작게 묶고, 사용자에게 전부 보인 절만 저장한다", () => {
  // 서버는 맡긴 결과를 step-input-max-chars 에서 자른다. 스킬의 상한은 그 절반보다 작아야 한다.
  const settings = readFileSync(
    join(
      import.meta.dir,
      "../../../backend/core/src/main/resources/application.yml",
    ),
    "utf8",
  );
  const server = Number(settings.match(/step-input-max-chars: (\d+)/)?.[1]);
  const ask = linkedinPart("맡겨져 돌 때 묻기");
  const limit = Number(
    ask.match(/합쳐 ([\d,]+)자까지만/)?.[1]?.replaceAll(",", ""),
  );
  expect(limit).toBeGreaterThan(0);
  expect(limit).toBeLessThan(server / 2);
  expect(ask).toContain("나머지 절은 「아직 안 보임」 으로 적는다");
  expect(ask).toContain("「모두 저장」 은 이름이 적힌 절에만 쓴다");
  expect(ask).toContain("묶음마다 한 번 확인받는다");
  expect(ask).toContain("앞 묶음의 승인을 다음 묶음에 쓰지 않는다");
  expect(linkedinPart("절마다 넣기")).toContain(
    "상태가 「대기」 인 절만 넣는다",
  );
  // 사용자에게 바로 답하는 대화는 나누지 않고 한 번만 묻는다.
  expect(linkedinPart("한 번 확인받기")).not.toContain("묶음");
});

test("LinkedIn 저장이 넘기기 카드로 간 절은 이어 받을 때 비교만 하고 다시 저장하지 않는다", () => {
  const handoff = linkedinPart("절마다 넣기")
    .split("\n")
    .find((line) => line.includes("`handed_off`"));
  expect(handoff).toContain("그 절을 「넘김」 으로 바꿔 적고");
  const resume = linkedinPart("이어서 맡겨질 때")
    .split("\n")
    .find((line) => line.includes("「넘김」 인 절은"));
  expect(resume).toContain("비교만 한다");
  expect(resume).toContain("값이 그대로거나 다르면 「실패」 로 적고 멈춘다");
  expect(resume).toContain(
    "「저장」 을 다시 누르거나 넘기기 카드를 다시 띄우지 않는다",
  );
});

// 정식 분석이 아니라고 밝히고 웹 검색으로 이어 가는 스킬이다(코디네이터 대리 2026-12-26, 사용자 확인 전).
const webFallbackSkills: Record<string, string> = {
  "position-recommender": "정식 분석이 아니라고 밝히고",
  "study-collection": "정식 추천이 아니라고 밝힌 뒤",
  "resume-review": "정식 평가가 아니라고 밝히고",
};

test("실행기가 실패하면 공고 추천, 읽을거리, 이력서 평가는 정식 결과가 아니라고 밝히고 이어 가고, 나머지는 웹 검색으로 대신하지 않는다", () => {
  // 실측(2026-11-23): `collect` 가 죽은 뒤 `finalize` 를 불렀다.
  for (const [name, notice] of Object.entries(webFallbackSkills)) {
    const skill = readFileSync(join(agentRoot, name, "SKILL.md"), "utf8");
    const line = skill
      .split("\n")
      .find((text) => text.includes("실행기 명령") && text.includes(notice));
    expect(line, name).toBeDefined();
    expect(skill, name).toMatch(
      /(큐와 리포트|후보풀과 리포트|실행기의 결과)를 직접 만들지 않는다/,
    );
  }
  for (const name of agentSkillNames.filter(
    (name) => !(name in webFallbackSkills),
  )) {
    const skill = readFileSync(join(agentRoot, name, "SKILL.md"), "utf8");
    const line = skill
      .split("\n")
      .find(
        (text) =>
          text.includes("실행기") &&
          text.includes("실패하면") &&
          text.includes("대신하지 않"),
      );
    expect(line, name).toBeDefined();
  }
  const position = readFileSync(
    join(agentRoot, "position-recommender", "SKILL.md"),
    "utf8",
  );
  const rule = position
    .split("\n")
    .find(
      (text) => text.includes("정식 분석") && text.includes("실행기 명령"),
    )!;
  for (const command of [
    "collect",
    "commit-company-tiers",
    "commit-analyses",
    "finalize",
  ])
    expect(rule).toContain(`\`${command}\``);
  const failures = readFileSync(
    join(agentRoot, "position-recommender", "references", "failures.md"),
    "utf8",
  );
  expect(failures).toContain("## 실행기 실패");
  expect(failures).toContain(
    "`collect` 가 실패했는데 `finalize` 를 부르지 않는다.",
  );
  const interview = readFileSync(
    join(agentRoot, "interview-practice", "SKILL.md"),
    "utf8",
  );
  expect(interview).toContain("실행기 없이 질문을 지어내거나");
});

test("비서용 스킬은 스킬 파일을 고치지 않는다고 적는다", () => {
  // 실측(2026-11-23): 비서가 절차가 막히자 스킬 편집 도구로 스킬을 고치려 했다.
  for (const directory of agentSkillDirs)
    expect(
      readFileSync(join(directory, "SKILL.md"), "utf8"),
      directory,
    ).toContain("스킬 파일은 고치지 않는다.");
});

test("이력서 스킬은 문장마다 근거를 적고 모델이 근거를 다시 읽어 판정하게 한다", () => {
  const read = (path: string) =>
    readFileSync(join(agentRoot, "resume-preparer", path), "utf8");
  expect(read("SKILL.md")).toContain("문장마다 근거를 하나 이상 적는다");
  expect(read("SKILL.md")).toContain("그 근거가 문장을 뒷받침할 때만 `safe`");
  expect(read("references/claim-model.md")).toContain(
    "근거를 다시 열어 문장과 하나씩 대조한다",
  );
});

test("공고 추천 스킬은 분석 정책이 있어도 모델이 기준에 맞을 공고를 먼저 고르고, 맞는 공고가 없으면 다른 직무로 채우지 않는다", () => {
  const skill = readFileSync(
    join(agentRoot, "position-recommender", "SKILL.md"),
    "utf8",
  );
  const start = skill.indexOf("### 볼 공고 고르기");
  expect(start).toBeGreaterThan(-1);
  const choose = skill.slice(start, skill.indexOf("\n## ", start));
  for (const text of [
    "`collect` 뒤에 늘 한다",
    "posting-list.txt",
    "posting-order.json",
    "제목의 낱말이 같은지가 아니라 하는 일이 맞는지로 고른다",
    "다른 직무로 채우지 않고 빈 배열로 둔다",
    "posting-list-2.txt",
    "RULE-ROLE-PICK",
  ])
    expect(choose).toContain(text);
  expect(skill).toContain(
    '<CAREER_LOCAL> position prepare --run <RUN_DIR> --run-model "$FOS_RUN_MODEL"',
  );
  expect(skill).toContain(
    '<CAREER_LOCAL> position commit-company-tiers --run <RUN_DIR> --run-model "$FOS_RUN_MODEL"',
  );
  expect(skill).toContain(
    '<CAREER_LOCAL> position commit-analyses --run <RUN_DIR> --run-model "$FOS_RUN_MODEL"',
  );
  expect(skill).toContain("고른 공고가 남았으면 더 볼지 묻는다");
  // 이미 분석한 공고는 목록에 없다. 고른 공고가 0건이어도 순위가 있으면 찾지 못했다고 하지 않는다.
  expect(skill).toContain("리포트 순위에 앞서 분석한 공고가 있으면");
  expect(skill).toContain(
    "순위와 「이전 기준」 이 모두 비었을 때만 맞는 공고를 찾지 못했다고",
  );
});
test("공고 추천 스킬은 description 앞에 요청 문구를 두고, 앞쪽 순서 절과 큐를 먼저 쓰라는 줄을 갖는다", () => {
  // 실측(2026-11-23): 비서가 스킬을 다 읽고도 `collect` 를 건너뛰고 웹 검색으로 공고를 찾았다.
  // 비서의 스킬 목록은 description 을 약 50자에서 자른다.
  const skill = readFileSync(
    join(agentRoot, "position-recommender", "SKILL.md"),
    "utf8",
  );
  const description =
    frontMatter(skill).match(/^description: (.+)$/m)?.[1] ?? "";
  expect(description.slice(0, 50)).toMatch(/공고 추천|포지션 추천|채용공고/);
  const sections = [...skill.matchAll(/^## (.+)$/gm)].map((match) => match[1]);
  expect(sections.slice(0, 2)).toEqual(["실행 환경", "순서"]);
  const order = skill.slice(
    skill.indexOf("## 순서"),
    skill.indexOf("\n## ", skill.indexOf("## 순서") + 1),
  );
  const steps = ["collect", "finalize", "file_space_put"].map((word) =>
    order.indexOf(word),
  );
  expect(steps.every((index) => index >= 0)).toBe(true);
  expect([...steps].sort((left, right) => left - right)).toEqual(steps);
  expect(
    order
      .split("\n")
      .some((line) => line.includes("web_search") && line.includes("않")),
  ).toBe(true);
});

// 번들한 실행기에 직접 묻는다. `runner/` 를 import 하면 plugin 의 타입 검사가 실행기 전체를 읽는다.
function runLocal(args: string[]): string {
  const result = Bun.spawnSync(
    [
      "bun",
      "--no-env-file",
      join(pluginRoot, "dist", "career-local.js"),
      ...args,
    ],
    {
      env: { PATH: process.env.PATH ?? "" },
      stdout: "pipe",
      stderr: "pipe",
    },
  );
  return (
    new TextDecoder().decode(result.stdout) +
    new TextDecoder().decode(result.stderr)
  );
}

test("면접 연습과 문서 관리 스킬이 적은 실행기 명령은 실제 명령이다", () => {
  const interview = readFileSync(
    join(agentRoot, "interview-practice", "SKILL.md"),
    "utf8",
  );
  const commands = [
    ...interview.matchAll(/<CAREER_LOCAL> interview ((?:personal )?[a-z]+)/g),
  ].map((match) => match[1]!);
  expect([...new Set(commands)].sort()).toEqual([
    "personal add",
    "personal disable",
    "personal list",
    "progress",
    "record",
    "select",
  ]);
  const usage = runLocal(["interview"]);
  for (const command of commands)
    expect(usage, command).toContain(`interview ${command}`);
  const positionHelp = runLocal(["position", "--help"]);
  const connectorSkill = readFileSync(
    join(agentRoot, "career-connector", "SKILL.md"),
    "utf8",
  );
  for (const match of connectorSkill.matchAll(
    /<CAREER_LOCAL> position ([a-z-]+)/g,
  ))
    expect(positionHelp, match[1]).toContain(match[1]!);
  expect(connectorSkill).toContain("library/profiles/");
  expect(connectorSkill).toContain("memory_remember");
  // 사용량 배지와 차트는 노트북 묶음의 값으로만 바꾸고, 묶음 스크립트가 실제로 있다.
  expect(connectorSkill).toContain("fos-career-agent-usage");
  expect(connectorSkill).toContain("캐시 읽기 포함");
  expect(
    existsSync(
      join(import.meta.dir, "../runner/agent-usage/profile_bundle.ts"),
    ),
  ).toBe(true);
});

test("비서용 스킬에는 복사되지 않는 파일이 없다", () => {
  for (const directory of agentSkillDirs) {
    for (const file of walk(directory)) {
      const path = relative(directory, file);
      expect(
        path === "SKILL.md" ||
          SKILL_PARTS.some((part) => path.startsWith(`${part}/`)),
        file,
      ).toBe(true);
    }
  }
});

test("실행기를 부르는 스킬은 플러그인 폴더의 원본을 읽지 않고 이 스킬의 절차만 따르라고 적는다", () => {
  // 실측(2026-11-21): 비서 에이전트가 `skills/` 원본의 실행 환경 문장을 읽고 수집 뒤에 멈췄다.
  for (const directory of agentSkillDirs) {
    const skill = readFileSync(join(directory, "SKILL.md"), "utf8");
    if (!skill.includes("${CLAUDE_PLUGIN_ROOT}")) continue;
    expect(skill, directory).toContain(
      "플러그인 폴더의 다른 파일에서 절차를 찾지 않는다.",
    );
  }
});

test("plugin.json 의 skills 가 agent-skills 를 가리키지 않는다", () => {
  // 비서용 스킬은 `assistant.json` 의 `agent_skills` 로만 설치한다. 여기서도 가리키면 셸 조건을 보지 않고 설치된다.
  expect(plugin.skills).toEqual([]);
});

const applicationSkills = [
  "application-package-writer",
  "resume-preparer",
  "resume-review",
  "interview-question-prep",
];

function markdownOf(name: string): Array<{ file: string; text: string }> {
  return walk(join(agentRoot, name))
    .filter((file) => file.endsWith(".md"))
    .map((file) => ({ file, text: readFileSync(file, "utf8") }));
}

test("비서용 스킬은 지운 작업본 동기화와 공통 프로필 명령, 스킬 밖을 가리키는 링크를 담지 않는다", () => {
  for (const name of agentSkillNames)
    for (const { file, text } of markdownOf(name))
      for (const banned of [
        "workspace begin",
        "workspace finish",
        "<CAREER_LOCAL> application-profile",
        "](../",
        "--env-file=",
        "sources/fos-study",
      ])
        expect({ file, banned, hit: text.includes(banned) }).toEqual({
          file,
          banned,
          hit: false,
        });
});

test("문서에 적은 실행기 이름이 모두 번들의 실제 실행기다", () => {
  const help = runLocal(["help"]);
  const known = [...help.matchAll(/^ {2}([a-z][a-z-]*) +/gm)].map(
    (match) => match[1]!,
  );
  expect(known).toContain("package");
  for (const name of agentSkillNames)
    for (const { file, text } of markdownOf(name))
      for (const match of text.matchAll(/<CAREER_LOCAL> ([a-z][a-z-]*)/g))
        expect(known, `${file} 의 ${match[1]}`).toContain(match[1]!);
});

test("지원 준비 스킬이 적은 package, resume, workspace 하위 명령은 번들 사용법에 있다", () => {
  const usage = {
    package: runLocal(["package"]),
    resume: runLocal(["resume"]),
  };
  const seen = new Set<string>();
  for (const name of applicationSkills)
    for (const { file, text } of markdownOf(name)) {
      for (const match of text.matchAll(
        /<CAREER_LOCAL> (package|resume) ([a-z][a-z-]*)/g,
      )) {
        seen.add(`${match[1]} ${match[2]}`);
        expect(
          usage[match[1] as "package" | "resume"],
          `${file} 의 ${match[0]}`,
        ).toContain(match[2]!);
      }
      for (const match of text.matchAll(/<CAREER_LOCAL> workspace ([a-z]+)/g))
        expect({ file, command: match[1] }).toEqual({ file, command: "paths" });
    }
  for (const command of [
    "package validate",
    "package render",
    "package report",
    "package question-schema",
    "resume export",
    "resume check-html",
    "resume validate-ledger",
    "resume build-bundle",
  ])
    expect([...seen], command).toContain(command);
});

test("면접 출처는 까닭과 주소를 보이고 확인받은 뒤에만 추가하고, 문서의 하위 명령은 번들 사용법에 있다", () => {
  const skill = readFileSync(
    join(agentRoot, "interview-question-prep", "SKILL.md"),
    "utf8",
  );
  expect(skill).toContain(
    "새 출처는 까닭과 주소를 사용자에게 보이고 확인받은 뒤에만 추가한다.",
  );
  const usage = runLocal(["interview-sources"]);
  const seen = new Set<string>();
  for (const { file, text } of markdownOf("interview-question-prep"))
    for (const match of text.matchAll(
      /<CAREER_LOCAL> interview-sources ([a-z]+)/g,
    )) {
      seen.add(match[1]!);
      expect(usage, file).toContain(`  ${match[1]}`);
    }
  expect([...seen].sort()).toEqual(["add", "collect", "disable", "list"]);
});

test("프로필 스킬의 설명은 비서의 목록에 보이는 앞부분에 LinkedIn 이 나온다", () => {
  const skill = readFileSync(
    join(agentRoot, "career-connector", "SKILL.md"),
    "utf8",
  );
  const description = skill.match(/^description: (.+)$/m)?.[1] ?? "";
  // 비서의 스킬 목록은 description 을 약 50자에서 자른다. 뒤에 적으면 LinkedIn 을 물어도 이 스킬을 읽지 않는다.
  expect(description.slice(0, 50)).toContain("LinkedIn");
});

test("본문이 가리키는 references 파일이 모두 있고, 다른 스킬의 문서를 가리키면 skill_view 로 읽으라고 적는다", () => {
  for (const name of agentSkillNames) {
    const skill = readFileSync(join(agentRoot, name, "SKILL.md"), "utf8");
    // 「`resume-preparer` 스킬의 `references/x.md`」 처럼 다른 스킬 이름 뒤에 온 경로는 그 스킬에서 찾는다.
    for (const match of skill.matchAll(
      /(?:`([a-z-]+)` 스킬의 )?(?:\]\(|`)references\/([A-Za-z0-9._-]+\.md)/g,
    )) {
      const owner = match[1] ?? name;
      expect(
        existsSync(join(agentRoot, owner, "references", match[2]!)),
        `${name}: ${owner}/references/${match[2]}`,
      ).toBe(true);
      if (owner !== name) expect(skill, name).toContain("`skill_view`");
    }
  }
  for (const name of [
    "application-package-writer",
    "resume-review",
    "interview-question-prep",
  ])
    expect(
      readFileSync(join(agentRoot, name, "SKILL.md"), "utf8"),
      name,
    ).toContain("`skill_view`");
});

test("지원 준비 스킬은 description 앞에 요청 문구를 두고, HTML 결과를 사본으로 만들어 「내 파일」 에 넣는다", () => {
  // 비서의 스킬 목록은 description 을 약 50자에서 자른다.
  const requests: Record<string, RegExp> = {
    "application-package-writer": /지원 준비|지원 패키지/,
    "resume-preparer": /이력서 준비|이력서 작성/,
    "resume-review": /이력서 평가|이력서 검토/,
    "interview-question-prep": /공고별 면접 질문/,
  };
  for (const [name, pattern] of Object.entries(requests)) {
    const skill = readFileSync(join(agentRoot, name, "SKILL.md"), "utf8");
    expect(
      (frontMatter(skill).match(/^description: (.+)$/m)?.[1] ?? "").slice(
        0,
        50,
      ),
      name,
    ).toMatch(pattern);
  }
  // 공고별 면접 질문 연습은 HTML 결과가 없다. 연습 기록이 작업 폴더의 SQLite 에 남는다.
  for (const name of [
    "application-package-writer",
    "resume-preparer",
    "resume-review",
  ]) {
    const skill = readFileSync(join(agentRoot, name, "SKILL.md"), "utf8");
    expect(skill, name).toContain("<CAREER_LOCAL> package report");
    const line = skill
      .split("\n")
      .find(
        (text) =>
          text.includes("file_space_put") && text.includes("건너뛰지 않는다"),
      );
    expect(line, name).toContain("`리포트 사본:` 줄의 경로");
    expect(skill, name).toContain("「내 파일」 줄");
  }
});

test("이력서 준비 스킬은 PDF 도구가 없으면 HTML 만 전달하고, 지원 패키지 스킬은 공통 프로필을 기억에서 읽고 사본을 지운다", () => {
  const resume = readFileSync(
    join(agentRoot, "resume-preparer", "SKILL.md"),
    "utf8",
  );
  expect(resume).toContain("`PDF 도구 없음`");
  expect(resume).toContain("7단계의 제출 묶음은 만들지 않는다");
  const application = readFileSync(
    join(agentRoot, "application-package-writer", "SKILL.md"),
    "utf8",
  );
  expect(application).toContain("「커리어: 지원서 공통 프로필」");
  expect(application).toContain("context/application-profile.md");
  expect(application).toContain("지원서 입력을 만든 뒤 그 파일을 지운다.");
});
