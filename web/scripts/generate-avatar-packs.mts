import { access, mkdir, readdir } from "node:fs/promises";
import { fileURLToPath, pathToFileURL } from "node:url";
import type { AvatarPack } from "../src/avatars/avatar-pack.ts";
import { writeGenerated } from "./write-generated.mts";

/**
 * `web/src/avatars/packs/` 의 팩 폴더를 읽어 고르는 목록, 그림의 표, 스타일의 모음을 만든다
 * (docs/features/chat/assistant-avatars/design.md 의 「팩」).
 *
 * <p>팩 폴더 하나를 더하면 셋에 함께 들어간다. 결과는 커밋하지 않고 개발 서버, 빌드, 타입 검사, 단위 테스트 전에 만든다.
 * 개발 서버를 띄운 채 팩을 더하거나 소개를 고쳤으면 `pnpm avatar-packs` 를 다시 돌린다.
 */

const PACKS = new URL("../src/avatars/packs/", import.meta.url);
const GENERATED = new URL("../src/avatars/generated/", import.meta.url);
const HEADER = "아바타 팩 폴더에서 만든 파일이다. 직접 고치지 않는다.";
const PACK_FILES = ["pack.ts", "figure.tsx", "figure.css"];

/** 팩 이름의 꼴이다. 계정에 저장할 이름이라 서버가 받는 꼴과 같다. */
const NAME = /^[a-z0-9-]{1,32}$/;

function packProblems(pack: AvatarPack, folder: string): string[] {
  return [
    ...(NAME.test(pack.name) ? [] : [`이름의 꼴이 틀리다: ${pack.name}`]),
    ...(folder === pack.name
      ? []
      : [`이름(${pack.name})이 폴더 이름과 다르다`]),
    ...(pack.label ? [] : ["보이는 이름이 없다"]),
    ...(pack.description ? [] : ["한 줄 소개가 없다"]),
    ...(Number.isInteger(pack.order) ? [] : ["순서가 정수가 아니다"]),
  ];
}

async function missingFiles(directory: URL): Promise<string[]> {
  const found = await Promise.all(
    PACK_FILES.map((file) =>
      access(new URL(file, directory)).then(
        () => true,
        () => false,
      ),
    ),
  );
  return PACK_FILES.filter((_, index) => !found[index]);
}

async function loadPack(folder: string, directory: URL) {
  const home = new URL(`${folder}/`, directory);
  const missing = await missingFiles(home);
  if (missing.length > 0)
    return { problems: missing.map((file) => `${file} 파일이 없다`) };
  const { avatarPack: pack } = (await import(
    new URL("pack.ts", home).href
  )) as { avatarPack?: AvatarPack };
  if (!pack) return { problems: ["`avatarPack` 을 내보내지 않는다"] };
  return { pack, problems: packProblems(pack, folder) };
}

/** 팩 폴더를 모두 읽어 고르는 순서대로 돌려준다. 값이 빠지거나 틀린 팩이 있으면 폴더와 까닭을 알리며 실패한다. */
export async function loadAvatarPacks(
  directory = PACKS,
): Promise<AvatarPack[]> {
  const folders = (await readdir(directory, { withFileTypes: true }))
    .filter((entry) => entry.isDirectory())
    .map((entry) => entry.name);
  if (folders.length === 0)
    throw new Error(`아바타 팩이 없다: ${fileURLToPath(directory)}`);
  const loaded = await Promise.all(
    folders.map(async (folder) => {
      const { pack, problems } = await loadPack(folder, directory);
      return { pack, problems: problems.map((text) => `${folder}: ${text}`) };
    }),
  );
  const problems = loaded.flatMap((entry) => entry.problems);
  const packs = loaded.flatMap(({ pack }) => (pack ? [pack] : []));
  const orders = packs.map(({ order }) => order);
  if (new Set(orders).size !== orders.length)
    problems.push(`순서가 같은 팩이 있다: ${orders.join(", ")}`);
  if (problems.length > 0) throw new Error(problems.join("\n"));
  return packs.sort((left, right) => left.order - right.order);
}

/** 생성할 파일의 이름과 내용이다. 목록에는 그림을 넣지 않아 서버 라우트와 Node 테스트가 목록만 읽을 수 있다. */
export function renderAvatarPacks(packs: AvatarPack[]): Record<string, string> {
  const list = packs.map(({ name, label, description }) => ({
    name,
    label,
    description,
  }));
  const figures = packs.map(
    ({ name }, index) =>
      `import { Figure as Figure${index} } from "../packs/${name}/figure";`,
  );
  const entries = packs.map(
    ({ name }, index) => `  "${name}": Figure${index},`,
  );
  return {
    "avatar-packs.css": `/* ${HEADER} */\n${packs.map(({ name }) => `@import "../packs/${name}/figure.css";`).join("\n")}\n`,
    "avatar-packs.ts": `// ${HEADER}\nexport const AVATAR_PACKS = ${JSON.stringify(list, null, 2)} as const;\n\nexport type AvatarPackName = (typeof AVATAR_PACKS)[number]["name"];\n`,
    "avatar-figures.ts": `// ${HEADER}\nimport type { AvatarFigureComponent } from "@/components/agent/avatar-figure";\nimport type { AvatarPackName } from "./avatar-packs";\n${figures.join("\n")}\n\nexport const AVATAR_FIGURES: Record<AvatarPackName, AvatarFigureComponent> = {\n${entries.join("\n")}\n};\n`,
  };
}

export async function generateAvatarPacks(packs = PACKS, output = GENERATED) {
  const files = renderAvatarPacks(await loadAvatarPacks(packs));
  await mkdir(output, { recursive: true });
  await Promise.all(
    Object.entries(files).map(([name, source]) =>
      writeGenerated(output, name, source),
    ),
  );
}

if (import.meta.url === pathToFileURL(process.argv[1] ?? "").href)
  await generateAvatarPacks();
