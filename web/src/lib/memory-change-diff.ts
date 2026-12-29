// Node 테스트가 읽는 런타임 모듈이라 상대 import 를 쓴다(rule-59).
import {
  diffItems,
  type DiffKind,
} from "../../packages/shared/src/lib/line-diff.ts";

/** 비교한 문장 하나다. `text` 는 뒤따르는 빈칸까지 원문 그대로다. */
export type ChangedSentence = { kind: DiffKind; text: string };

/** 바뀌지 않아 접은 문단의 수이거나, 문장마다 바뀜을 적은 문단이다. */
export type MemoryChangeBlock =
  | { kind: "folded"; count: number }
  | { kind: "changed"; sentences: ChangedSentence[] };

type Sentence = { text: string; startsParagraph: boolean };

/**
 * 문장 부호와 빈칸 뒤에서 나눈다. 「2026. 3. 5.」 와 「1. 첫째」 의 숫자 뒤 마침표에서는 나누지 않는다. `Intl.Segmenter` 는 소문자로 시작하는 다음 문장을
 * 앞 문장에 붙여 쓰지 않는다.
 */
const SENTENCE_BREAK = /(?<=(?:\D\.|[!?。…])["'”’)\]]*\s+)(?=\S)/u;

/** 빈 줄을 뺀 한 줄이 한 문단이다. 기억은 목록이 많아 빈 줄로 나누면 한 줄만 바뀌어도 목록 전체가 펼쳐진다. */
function paragraphsOf(text: string): string[] {
  return text
    .split(/\r?\n/)
    .map((line) => line.trimEnd())
    .filter((line) => line !== "");
}

function sentencesOf(paragraphs: string[]): Sentence[] {
  return paragraphs.flatMap((paragraph) =>
    paragraph.split(SENTENCE_BREAK).map((text, index) => ({
      text,
      startsParagraph: index === 0,
    })),
  );
}

/** 이어진 바뀐 문단을 문장 단위로 다시 비교한다. 문단의 첫 문장마다 새 문단을 연다. */
function changedBlocks(removed: string[], added: string[]) {
  const blocks: { kind: "changed"; sentences: ChangedSentence[] }[] = [];
  for (const { kind, item } of diffItems(
    sentencesOf(removed),
    sentencesOf(added),
    (sentence) => sentence.text.trim(),
  )) {
    if (item.startsParagraph || blocks.length === 0)
      blocks.push({ kind: "changed", sentences: [] });
    blocks.at(-1)!.sentences.push({ kind, text: item.text });
  }
  return blocks;
}

/**
 * 고치기 전과 뒤의 본문을 문장 단위로 비교하고 바뀌지 않은 문단은 수만 남긴다. 문장의 순서만 바뀌면 옮긴 문장이 한 번 빠지고 한 번 더해진다. 바뀐
 * 문장이 없으면 빈 목록이다.
 */
export function memoryChangeBlocks(
  before: string,
  after: string,
): MemoryChangeBlock[] {
  const blocks: MemoryChangeBlock[] = [];
  let same = 0;
  let removed: string[] = [];
  let added: string[] = [];
  const closeChange = () => {
    const region = changedBlocks(removed, added);
    // 줄만 나누거나 합쳐 더하거나 뺀 문장이 하나도 없는 구간만 바뀌지 않은 문단으로 센다. 첫 문장만 뺀 문단은 남은 문장이 따로 떨어져도 바뀐 문단이다
    if (
      region.every((block) =>
        block.sentences.every((sentence) => sentence.kind === "same"),
      )
    ) {
      same += region.length;
    } else {
      foldSame();
      blocks.push(...region);
    }
    removed = [];
    added = [];
  };
  const foldSame = () => {
    if (same > 0) blocks.push({ kind: "folded", count: same });
    same = 0;
  };
  for (const { kind, item } of diffItems(
    paragraphsOf(before),
    paragraphsOf(after),
    (paragraph) => paragraph,
  )) {
    if (kind === "removed") removed.push(item);
    else if (kind === "added") added.push(item);
    else {
      closeChange();
      same += 1;
    }
  }
  closeChange();
  foldSame();
  return blocks.some((block) => block.kind === "changed") ? blocks : [];
}
