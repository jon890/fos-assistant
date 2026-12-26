import assert from "node:assert/strict";
import { join } from "node:path";
import test, { type TestContext } from "node:test";
import type { ReactNode } from "react";
import type { SkillDetailView } from "../../src/lib/skill.ts";
import {
  elementsOf,
  loadLiveScreen,
  mountScreen,
  settle,
} from "../node/live-screen.ts";

/**
 * 스킬 편집기가 저장하기 전에 막는 것과 서버의 거절을 바꾸는 문구를 서버 없이 본다(docs/features/agent/agent-skill/design.md).
 * 칸과 단추에 넘긴 함수를 그대로 부르고 네트워크만 바꾼다. 오류가 실제로 보이는 것은 skills.spec.ts 가 본다.
 */

const AGENT = join(import.meta.dirname, "../../src/components/agent");
const CODE = "helper";
const pushed: string[] = [];

const { SkillEditor } = loadLiveScreen<{
  SkillEditor: (props: {
    code: string;
    initial: SkillDetailView | null;
  }) => ReactNode;
}>(join(AGENT, "skill-editor.tsx"), {
  "next/navigation": {
    useRouter: () => ({ push: (path: string) => pushed.push(path) }),
  },
});
const { SkillFilesEditor } = loadLiveScreen<{ SkillFilesEditor: unknown }>(
  join(AGENT, "skill-files-editor.tsx"),
);

function skillMd(name: string, description: string): string {
  return `---\nname: ${name}\ndescription: ${description}\n---\n# 본문\n`;
}

const EMPTY_LIST = {
  skills: [],
  editable: true,
  skillsToolsetEnabled: true,
  uploadLimit: 30,
};

/** 편집기를 열고, 사람이 하는 일마다 함수 하나를 준다. `saves` 는 보낸 저장 요청이다. */
function openEditor(
  t: TestContext,
  {
    initial = null,
    list = EMPTY_LIST,
    save = () => Response.json({}),
  }: {
    initial?: SkillDetailView | null;
    list?: object;
    save?: () => Response;
  } = {},
) {
  pushed.length = 0;
  const saves: { path: string; body: unknown }[] = [];
  t.mock.method(
    globalThis,
    "fetch",
    async (path: string, init?: RequestInit) => {
      if (init?.method !== "PUT") return Response.json(list);
      saves.push({ path, body: JSON.parse(String(init.body)) });
      return save();
    },
  );
  const drawn = mountScreen(SkillEditor, { code: CODE, initial });
  const find = (matches: (props: Record<string, unknown>) => boolean) => {
    const [found] = elementsOf(drawn(), ({ props }) => matches(props), [
      SkillFilesEditor,
    ]);
    assert.ok(found, "화면에 그 칸이 없다");
    return found.props;
  };
  const type = async (
    matches: (props: Record<string, unknown>) => boolean,
    value: string,
  ) => {
    (find(matches).onChange as (event: unknown) => void)({ target: { value } });
    await settle();
  };
  return {
    saves,
    name: (value: string) =>
      type(({ placeholder }) => placeholder === "weekly-plan", value),
    body: (value: string) =>
      type((props) => props["aria-label"] === "SKILL.md 본문", value),
    place: (fileName: string, value: string) =>
      type((props) => props["aria-label"] === `${fileName} 위치`, value),
    async upload(...files: File[]) {
      const input = { files, value: "" };
      (
        find(({ type: kind }) => kind === "file").onChange as (
          event: unknown,
        ) => void
      )({ currentTarget: input });
      await settle();
    },
    async save() {
      (find(({ children }) => children === "저장").onClick as () => void)();
      await settle();
    },
    alerts: () =>
      elementsOf(drawn(), ({ props }) => props.role === "alert").map(
        ({ props }) => props.children,
      ),
    paths: () =>
      (
        elementsOf(drawn(), ({ type: kind }) => kind === SkillFilesEditor)[0]!
          .props.files as { directory: string; fileName: string }[]
      ).map(({ directory, fileName }) => `${directory}/${fileName}`),
  };
}

const text = (name: string, content: string) =>
  new File([content], name, { type: "text/markdown" });

test("규칙에 어긋난 SKILL.md 는 저장 요청을 보내지 않고 까닭을 알린다", async (t) => {
  const editor = openEditor(t);
  await editor.name("weekly");
  for (const [body, message] of [
    ["# 앞머리가 없어요\n", "SKILL.md 맨 위에 --- 로 감싼 앞머리가 필요해요."],
    [
      skillMd("another", "이름이 달라요"),
      "앞머리의 name 이 스킬 이름과 같아야 해요.",
    ],
    [skillMd("weekly", ""), "앞머리에 description 을 적어 주세요."],
    [
      "---\nname: weekly\ndescription: 본문이 없어요\n---\n\n  \n",
      "SKILL.md 앞머리 아래에 스킬 본문을 적어 주세요.",
    ],
    [
      skillMd("weekly", "가".repeat(1025)),
      "description 은 1,024자까지 쓸 수 있어요.",
    ],
    [
      skillMd("weekly", "가".repeat(61)),
      "새 스킬의 description 은 60자까지 쓸 수 있어요. 지금은 61자예요. 자세한 설명은 본문에 적어 주세요.",
    ],
  ] as const) {
    await editor.body(body);
    await editor.save();
    assert.deepEqual(editor.alerts(), [message]);
  }
  assert.deepEqual(editor.saves, []);

  // 60자는 막지 않는다. 앞의 오류도 지운다.
  await editor.body(skillMd("weekly", "가".repeat(60)));
  await editor.save();
  assert.deepEqual(editor.alerts(), []);
  assert.equal(editor.saves.length, 1);
  assert.deepEqual(pushed, [`/agents/${CODE}`]);
});

test("참고 파일이 20개나 10만 자, 합계 1MB 를 넘으면 저장 요청을 보내지 않는다", async (t) => {
  const most = 100_000;
  for (const [files, message] of [
    [
      Array.from({ length: 21 }, (_, i) => text(`f${i + 1}.md`, "x")),
      /^참고 파일은 20개까지 둘 수 있어요\.$/,
    ],
    [
      [text("long.md", "x".repeat(most + 1))],
      /^long\.md 파일이 100,000자를 넘어요\./,
    ],
    [
      Array.from({ length: 11 }, (_, i) =>
        text(`big${i + 1}.md`, "x".repeat(most)),
      ),
      /합쳐 1MB 까지 저장할 수 있어요\./,
    ],
  ] as const) {
    const editor = openEditor(t);
    await editor.name("over-limit");
    await editor.body(skillMd("over-limit", "한도를 넘어요"));
    await editor.upload(...files);
    assert.equal(editor.paths().length, files.length);
    await editor.save();
    assert.equal(editor.alerts().length, 1);
    assert.match(String(editor.alerts()[0]), message);
    assert.deepEqual(editor.saves, []);
    t.mock.restoreAll();
  }

  // 한도에 꼭 맞으면 저장한다.
  const editor = openEditor(t);
  await editor.name("at-limit");
  await editor.body(skillMd("at-limit", "한도에 맞아요"));
  await editor.upload(
    text("long.md", "x".repeat(most)),
    ...Array.from({ length: 19 }, (_, i) => text(`f${i + 1}.md`, "x")),
  );
  await editor.save();
  assert.deepEqual(editor.alerts(), []);
  assert.equal(editor.saves.length, 1);
});

test("텍스트가 아닌 파일은 올리지 않고 까닭을 알린다", async (t) => {
  const editor = openEditor(t);
  const png = new Uint8Array([0x89, 0x50, 0x4e, 0x47, 0]);
  await editor.upload(
    new File([png], "photo.png", { type: "image/png" }),
    new File([png], "renamed.md", { type: "text/markdown" }),
    text("note.md", "글"),
  );
  assert.deepEqual(editor.alerts(), [
    "photo.png: 텍스트 파일만 올릴 수 있어요. renamed.md: 텍스트 파일만 올릴 수 있어요.",
  ]);
  assert.deepEqual(editor.paths(), ["references/note.md"]);
});

test("올린 스킬이 한도만큼 있거나 같은 이름이 있으면 새 스킬을 저장하지 않는다", async (t) => {
  const filled = (name: string) => ({
    name,
    description: "한도를 채워요",
    source: "UPLOADED",
    enabled: true,
  });
  for (const [skills, message] of [
    [
      Array.from({ length: 30 }, (_, i) => filled(`filled-${i + 1}`)),
      "스킬은 에이전트마다 최대 30개까지 만들 수 있어요.",
    ],
    [[filled("one-more")], "이미 같은 이름의 스킬이 있어요."],
  ] as const) {
    const editor = openEditor(t, { list: { ...EMPTY_LIST, skills } });
    await editor.name("one-more");
    await editor.body(skillMd("one-more", "하나 더예요"));
    await editor.save();
    assert.deepEqual(editor.alerts(), [message]);
    assert.deepEqual(editor.saves, []);
    t.mock.restoreAll();
  }
});

test("서버가 거절하면 영어 원문 대신 한국어 문구를 보이고 편집기에 남는다", async (t) => {
  for (const [code, message] of [
    [
      "VALIDATION_FAILED",
      "스킬 내용이 저장 규칙에 맞지 않아요. 앞머리와 파일을 확인해 주세요.",
    ],
    [
      "SKILL_NAME_TAKEN",
      "이미 쓰고 있는 이름이에요. 다른 스킬 이름을 골라 주세요.",
    ],
  ] as const) {
    const editor = openEditor(t, {
      save: () =>
        Response.json(
          { code, message: "SKILL.md frontmatter is not valid YAML" },
          { status: 400 },
        ),
    });
    await editor.name("rejected");
    await editor.body(skillMd("rejected", "서버가 거절해요"));
    await editor.save();
    assert.equal(editor.saves.length, 1);
    assert.deepEqual(editor.alerts(), [message]);
    assert.deepEqual(pushed, []);
    t.mock.restoreAll();
  }
});

test("손대지 않은 참고 파일은 경로만 보내고, 고치거나 옮긴 파일은 내용을 보낸다", async (t) => {
  const file = (path: string, content: string) => ({
    path,
    size: content.length,
    content,
  });
  const editor = openEditor(t, {
    initial: {
      name: "weekly",
      body: skillMd("weekly", "고치기 전"),
      files: [
        file("references/keep.md", "그대로"),
        file("references/a.md", "글"),
      ],
    } as unknown as SkillDetailView,
  });
  await editor.upload(text("new.md", "새 양식"));
  await editor.place("new.md", "templates");
  await editor.place("a.md", "templates");
  await editor.save();
  assert.deepEqual(editor.saves, [
    {
      path: `/api/agents/${CODE}/skills/weekly`,
      body: {
        skillMd: skillMd("weekly", "고치기 전"),
        files: [
          { path: "references/keep.md" },
          { path: "templates/a.md", content: "글" },
          { path: "templates/new.md", content: "새 양식" },
        ],
      },
    },
  ]);
});
