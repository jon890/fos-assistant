/**
 * 에이전트가 답 끝에 둔 `<ask>` 블록을 읽어 선택 카드로 그릴 모양으로 바꾼다.
 *
 * 형식은 Control Plane 이 실행마다 instructions 에 적어 준다(`AskFormat`). 두 곳이 같은 형식을 말해야 한다.
 * 서버 짝은 backend `AnswerBlocks` 이고 답함 사례 표 `test/fixtures/ask-answered.json` 을 두 쪽 테스트가 함께 읽는다.
 *
 * 에이전트의 답은 믿지 않는 글이다(ADR-009). 태그를 HTML 로 읽지 않고 정해 둔 모양만 글자로 골라낸다.
 * 모양이 어긋나면 카드로 그리지 않고 원문을 코드 블록으로 보인다. 틀린 카드보다 읽을 수 있는 글이 낫다.
 */
import { emojiOf, readAttributes, unescape } from "./block-text.ts";

/** `emoji` 는 그림 문자 하나일 때만 있다. 어긋난 이모지는 버리고 카드는 그린다(warm-companion 설계 DECISION9) */
export type AskOption = {
  label: string;
  description: string | null;
  emoji: string | null;
  recommended: boolean;
};
export type AskQuestion = {
  header: string | null;
  text: string;
  multiple: boolean;
  options: AskOption[];
  /** 왜 묻는지 한 줄이다. 맡은 에이전트의 질문 카드에만 있다(delegated-ask 스펙 DECISION4) */
  why?: string | null;
  /** 권장 선택지의 이유다. 맡은 에이전트의 질문 카드에서 선택지가 있는 질문에만 있다 */
  reason?: string | null;
};
export type Ask = { questions: AskQuestion[] };

export const MAX_QUESTIONS = 4;
export const MAX_OPTIONS = 6;
export const MAX_HEADER = 40;
export const MAX_TEXT = 400;
export const MAX_LABEL = 120;
export const MAX_DESCRIPTION = 240;

export const ASK_OPEN = "<ask>";
export const ASK_CLOSE = "</ask>";

/** `<ask>` 부터 `</ask>` 까지를 읽는다. 모양이 어긋나면 null 이다. */
export function parseAsk(raw: string): Ask | null {
  const lines = raw
    .split("\n")
    .map((line) => line.trim())
    .filter((line) => line.length > 0);
  if (lines[0] !== ASK_OPEN || lines.at(-1) !== ASK_CLOSE) return null;

  const questions: AskQuestion[] = [];
  // 선택지를 question 안에 넣은 꼴(`<question>문장` 뒤 option, `</question>` 로 닫음)을 읽는다.
  let nestedOpen = false;
  // 한 줄 question 뒤에 남는 `</question>` 줄은 질문마다 한 번만 받는다.
  let strayUsed = false;
  for (const line of lines.slice(1, -1)) {
    if (line === "</question>") {
      const current = questions.at(-1);
      if (nestedOpen) {
        nestedOpen = false;
      } else if (current && current.options.length > 0 && !strayUsed) {
        strayUsed = true;
      } else {
        return null;
      }
      continue;
    }
    const question =
      /^<question((?:\s+[a-z]+="[^"]*")*)\s*>(.*?)(<\/question>)?$/.exec(line);
    if (question) {
      if (nestedOpen) return null;
      nestedOpen = question[3] === undefined;
      strayUsed = false;
      if (question[2].includes("<")) return null;
      const attributes = readAttributes(question[1]);
      const text = unescape(question[2]).trim();
      if (text.length === 0 || text.length > MAX_TEXT) return null;
      const header = attributes.header?.trim() || null;
      if (header !== null && header.length > MAX_HEADER) return null;
      questions.push({
        header,
        text,
        multiple: attributes.multiple === "true",
        options: [],
      });
      continue;
    }
    const option = /^<option((?:\s+[a-z]+="[^"]*")*)\s*>(.*)<\/option>$/.exec(
      line,
    );
    if (option) {
      const current = questions.at(-1);
      if (!current) return null;
      const label = unescape(option[2]).trim();
      if (label.length === 0 || label.length > MAX_LABEL) return null;
      const attributes = readAttributes(option[1]);
      const description = attributes.description?.trim() || null;
      if (description !== null && description.length > MAX_DESCRIPTION)
        return null;
      current.options.push({
        label,
        description,
        emoji: emojiOf(attributes.emoji),
        recommended: attributes.recommended === "true",
      });
      continue;
    }
    return null;
  }

  if (nestedOpen) return null;
  if (questions.length === 0 || questions.length > MAX_QUESTIONS) return null;
  if (questions.some((question) => question.options.length > MAX_OPTIONS))
    return null;
  // 같은 이름의 선택지가 둘이면 어느 것을 골랐는지 구분할 수 없다.
  if (
    questions.some(
      (question) =>
        new Set(question.options.map((option) => option.label)).size !==
        question.options.length,
    )
  ) {
    return null;
  }
  return { questions };
}

/**
 * 질문 하나를 그릴 모양이다. 에이전트가 고르지 않고 선택지의 모양으로 화면이 고른다(warm-companion 스펙 DECISION2).
 *
 * - `free`: 선택지가 없어 입력칸만 둔다
 * - `rows`: 설명이 있는 목록 행
 * - `chips`: 알약 칩
 * - `tiles`: 큰 이모지 타일 두 줄 칸
 */
export type AskLayout = "free" | "rows" | "chips" | "tiles";

/** 스펙 "선택 카드의 고르는 기준" 의 위 줄부터 맞는 것 하나를 고른다. */
export function askLayout(question: AskQuestion): AskLayout {
  if (question.options.length === 0) return "free";
  if (question.options.some((option) => option.description !== null))
    return "rows";
  if (question.multiple) return "chips";
  if (question.options.every((option) => option.emoji !== null)) return "tiles";
  return "chips";
}

/** 질문이 하나이고 하나만 고르는 카드는 선택지를 누르면 바로 보낸다(warm-companion 스펙 DECISION3). */
export function quickAnswer(ask: Ask): boolean {
  if (ask.questions.length !== 1) return false;
  const [question] = ask.questions;
  return !question.multiple && question.options.length > 0;
}

/** 추천 선택지를 원래 순서대로 앞에, 나머지를 원래 순서대로 뒤에 둔다. */
export function orderedOptions(question: AskQuestion): AskOption[] {
  return [
    ...question.options.filter((option) => option.recommended),
    ...question.options.filter((option) => !option.recommended),
  ];
}

/** 처음부터 골라 둘 값이다. 하나 고르기는 첫 추천 하나, 여러 개 고르기는 추천 모두다. */
export function initialChoices(ask: Ask): string[][] {
  return ask.questions.map((question) => {
    const recommended = orderedOptions(question)
      .filter((option) => option.recommended)
      .map((option) => option.label);
    return question.multiple ? recommended : recommended.slice(0, 1);
  });
}

/**
 * 고른 답을 다음 메시지로 보낼 글로 만든다.
 *
 * 질문마다 한 줄이다. 이름표가 있으면 이름표를, 없으면 질문을 앞에 둔다. 그래야 에이전트가 무엇에 대한 답인지 안다.
 */
export function formatAnswers(ask: Ask, answers: string[][]): string {
  return ask.questions
    .map(
      (question, index) =>
        `${question.header ?? question.text}: ${answers[index].join(", ")}`,
    )
    .join("\n");
}

/** 바로 다음 사용자 메시지가 이 카드의 답이면 질문 순서대로 고른 값을 되찾는다. */
export function recoverAnswers(ask: Ask, content: string): string[][] | null {
  const lines = content.split("\n");
  if (lines.length !== ask.questions.length) return null;

  const answers: string[][] = [];
  for (const [index, question] of ask.questions.entries()) {
    const prefix = `${question.header ?? question.text}: `;
    const line = lines[index];
    if (!line.startsWith(prefix) || line.length === prefix.length) return null;
    const value = line.slice(prefix.length);
    if (!question.multiple) {
      answers.push([value]);
      continue;
    }

    const picked: string[] = [];
    let remaining = value;
    let lastOption = -1;
    while (remaining.length > 0) {
      // 긴 이름을 먼저 본다. 쉼표가 든 선택지를 둘로 잘못 나누지 않기 위해서다.
      const match = question.options
        .map((option, optionIndex) => ({ label: option.label, optionIndex }))
        .filter(
          ({ label, optionIndex }) =>
            optionIndex > lastOption &&
            (remaining === label || remaining.startsWith(`${label}, `)),
        )
        .sort((left, right) => right.label.length - left.label.length)[0];
      if (!match) {
        picked.push(remaining); // 목록에 없는 나머지는 직접 입력한 답이다.
        break;
      }
      picked.push(match.label);
      lastOption = match.optionIndex;
      remaining =
        remaining === match.label
          ? ""
          : remaining.slice(match.label.length + 2);
      if (remaining.length === 0 && value.endsWith(", ")) return null;
    }
    answers.push(picked);
  }
  return answers;
}
