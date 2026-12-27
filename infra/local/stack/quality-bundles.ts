// Control Plane 이 기동 때 읽을 품질 묶음 자리를 채운다.
import {
  existsSync,
  mkdirSync,
  readFileSync,
  readdirSync,
  rmSync,
  writeFileSync,
} from "node:fs";
import { join } from "node:path";

import { readQualityBundles } from "../shared/quality-bundles.ts";
import { treeHash } from "./content-hash.ts";
import { PATHS } from "./paths.ts";

type SlotBundle = { questions: { id: string }[] };

function previousBundles(dir: string): Map<string, SlotBundle> {
  const names = existsSync(dir)
    ? readdirSync(dir).filter((name) => name.endsWith(".json"))
    : [];
  return new Map(
    names.map((name) => [
      name,
      JSON.parse(readFileSync(join(dir, name), "utf8")) as SlotBundle,
    ]),
  );
}

/**
 * 앞서 준비한 묶음과 문항 가운데 이제 없는 것을 쉬는 것으로 남긴다. 서버는 파일에서 사라진 문항을 그대로 돌리므로, 로컬에서 id 를 바꾸거나 빼면 옛 문항이 함께 돈다.
 * 한 번 쉰 것도 다음에 다시 적어, 평가 DB 를 새로 만들지 않은 슬롯에서 계속 쉰다.
 */
export function restRemoved(
  previous: Map<string, SlotBundle>,
  files: Map<string, string>,
): Map<string, SlotBundle> {
  const bundles = new Map<string, SlotBundle>();
  for (const [name, text] of files)
    bundles.set(name, JSON.parse(text) as SlotBundle);
  for (const [name, old] of previous) {
    const now = bundles.get(name);
    const kept = new Set(now?.questions.map(({ id }) => id));
    const removed = old.questions
      .filter(({ id }) => !kept.has(id))
      .map((question) => ({ ...question, resting: true }));
    bundles.set(
      name,
      now
        ? { ...now, questions: [...now.questions, ...removed] }
        : ({ ...old, resting: true, questions: removed } as SlotBundle),
    );
  }
  return bundles;
}

/** 묶음과 모든 문항의 rev 를 같은 값으로 적는다. */
function withRev(bundle: SlotBundle, rev: number): string {
  return JSON.stringify({
    ...bundle,
    rev,
    questions: bundle.questions.map((question) => ({ ...question, rev })),
  });
}

/**
 * 품질 묶음 자리를 만든다. 운영 묶음에 로컬 시나리오 묶음을 더한다. Control Plane 은 평가 DB 에 붙을 때만 읽는다.
 *
 * 슬롯의 평가 DB 는 다시 띄워도 남아, 문항을 고치고 rev 를 그대로 두면 옛 글로 돈다. 고치는 동안 rev 를 올리지 않아도 되게 부를 때마다 커지는 값을 적는다.
 * 글이 그대로면 서버는 새 버전을 만들지 않는다.
 *
 * 앞서 준비한 자리에 있던 문항이 사라졌으면 쉬게 한다.
 *
 * @returns 바뀐 묶음이 있는지 견주는 값. 때마다 달라지는 rev 는 넣지 않는다
 */
export function writeBundles(
  bundleDir: string = PATHS.bundles,
  rev = Math.floor(Date.now() / 1000),
): string {
  const { files } = readQualityBundles();
  const bundles = restRemoved(previousBundles(bundleDir), files);
  rmSync(bundleDir, { recursive: true, force: true });
  mkdirSync(bundleDir, { recursive: true });
  for (const [name, text] of files) writeFileSync(join(bundleDir, name), text);
  const hash = treeHash(bundleDir);
  for (const [name, bundle] of bundles)
    writeFileSync(join(bundleDir, name), withRev(bundle, rev));
  return hash;
}
