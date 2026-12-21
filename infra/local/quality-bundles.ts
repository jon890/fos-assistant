import { readFileSync, readdirSync } from "node:fs";
import { join } from "node:path";
import { fileURLToPath } from "node:url";

const ROOT = fileURLToPath(new URL("../..", import.meta.url));
const BUNDLE_DIR = "backend/core/src/main/resources/quality/bundles";
const LEGACY_DIR = "scripts/dev/scenarios";
const ID = /^[a-z0-9][a-z0-9-]*$/;

type Question = {
  id: string;
  tag: string;
  local?: boolean;
  turns: Record<string, unknown>[];
  expect?: Record<string, unknown>;
};
type QuestionRef = {
  question: string;
  bundle?: string;
  id?: string;
  tag?: string;
  expect?: Record<string, unknown>;
  omitActions?: boolean;
};
type Bundle = {
  id: string;
  title: string;
  timeoutMinutes?: number;
  pass?: Record<string, unknown>;
  questions: Question[];
};
type LocalScenario = {
  title: string;
  timeoutMinutes?: number;
  pass?: Bundle["pass"];
  questions?: (string | QuestionRef)[];
};
type SourceBundle = Bundle & { localScenarios?: Record<string, LocalScenario> };

function jsonFiles(dir: string) {
  return readdirSync(dir)
    .filter((file) => file.endsWith(".json"))
    .sort()
    .map((file) => ({
      name: file.slice(0, -5),
      text: readFileSync(join(dir, file), "utf-8"),
    }));
}

/** 로컬 시나리오와 Control Plane 에 넣을 묶음을 같은 원본에서 만든다. */
export function readQualityBundles(root = ROOT) {
  const sources = new Map<string, SourceBundle>();
  const files = new Map<string, string>();
  const scenarios = new Map<string, { text: string; sources: string[] }>();
  const addFile = (id: string, contents: string) => {
    if (!ID.test(id) || files.has(`${id}.json`))
      throw new Error(`틀리거나 중복된 묶음 id: ${id}`);
    files.set(`${id}.json`, contents);
  };
  for (const { name, text } of jsonFiles(join(root, BUNDLE_DIR))) {
    const bundle = JSON.parse(text) as SourceBundle;
    sources.set(name, bundle);
    addFile(name, text);
  }
  for (const [owner, bundle] of sources) {
    for (const [name, scenario] of Object.entries(
      bundle.localScenarios ?? {},
    )) {
      if (!ID.test(name) || scenarios.has(name))
        throw new Error(`틀리거나 중복된 로컬 시나리오 이름: ${name}`);
      const inputs = new Set([owner]);
      const { questions: refs, timeoutMinutes, pass, ...options } = scenario;
      let config: Record<string, unknown> = { ...options, useBundle: owner };
      if (refs !== undefined) {
        if (refs.length === 0) throw new Error(`${name}: 문항을 지정한다`);
        const questions = refs.map((entry) => {
          const ref = typeof entry === "string" ? { question: entry } : entry;
          const source = ref.bundle ?? owner;
          inputs.add(source);
          const question = sources
            .get(source)
            ?.questions.find((q) => q.id === ref.question);
          if (!question)
            throw new Error(`${name}: ${source}/${ref.question} 문항이 없다`);
          const { local: _local, ...selected } = question;
          return {
            ...selected,
            id: ref.id ?? selected.id,
            tag: ref.tag ?? selected.tag,
            turns: ref.omitActions
              ? selected.turns.map(({ actions: _actions, ...turn }) => turn)
              : selected.turns,
            expect: ref.expect
              ? { ...selected.expect, ...ref.expect }
              : selected.expect,
          };
        });
        if (
          new Set(questions.map((question) => question.id)).size !==
          questions.length
        )
          throw new Error(`${name}: 문항 id 가 중복된다`);
        const localBundle: Bundle = {
          id: `local-${name}`,
          title: scenario.title,
          timeoutMinutes: timeoutMinutes ?? bundle.timeoutMinutes,
          pass: pass ?? bundle.pass,
          questions,
        };
        addFile(localBundle.id, JSON.stringify(localBundle, null, 2) + "\n");
        config = { ...options, bundle: localBundle };
      }
      scenarios.set(name, {
        text: JSON.stringify(config),
        sources: [...inputs].map((id) => `${BUNDLE_DIR}/${id}.json`),
      });
    }
  }
  // 구매 시나리오도 기능 묶음으로 옮기면 이 폴더 읽기를 지운다.
  for (const { name, text } of jsonFiles(join(root, LEGACY_DIR))) {
    if (scenarios.has(name))
      throw new Error(`중복된 로컬 시나리오 이름: ${name}`);
    const { bundle } = JSON.parse(text) as { bundle?: Bundle };
    if (bundle) addFile(bundle.id, JSON.stringify(bundle, null, 2) + "\n");
    scenarios.set(name, { text, sources: [`${LEGACY_DIR}/${name}.json`] });
  }
  return { files, scenarios };
}
