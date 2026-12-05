import { recoverAnswers, type Ask } from "./ask.ts";
import { splitAnswer } from "./answer-blocks.ts";

/**
 * 지난 선택 카드를 열어 두는 규칙이다(open-ask-cards 스펙 DECISION1, DECISION5, DECISION13, DECISION14).
 *
 * <p>카드는 그 카드가 든 답이 저장된 때부터 하루 동안 열려 있다. 답함은 그 답을 가리키거나 바로 뒤에 온 내 글 가운데
 * 카드의 답 꼴("이름표: 고른 답")이 있는지로 정한다. 서버 짝은 backend `AskAnswers` 이고 사례 표 `test/fixtures/ask-answered.json` 을
 * 두 쪽 테스트가 함께 읽는다.
 */

/** 카드를 열어 두는 시간이다 */
export const ASK_OPEN_MS = 24 * 60 * 60 * 1000;

/** 카드가 닫히는 서버 시각(밀리초)이다. 저장 시각을 모르면 null 이다 */
export function askDeadline(createdAt: string | undefined): number | null {
  if (!createdAt) return null;
  const saved = Date.parse(createdAt);
  return Number.isNaN(saved) ? null : saved + ASK_OPEN_MS;
}

/** 글 가운데 처음으로 이 카드의 답 꼴인 것에서 질문별 답을 되찾는다. 없으면 null 이다 */
export function answeredFrom(
  ask: Ask,
  texts: readonly string[],
): string[][] | null {
  for (const text of texts) {
    const answers = recoverAnswers(ask, text);
    if (answers) return answers;
  }
  return null;
}

/** 인용 상자가 보일 카드다. `askIndex` 는 답 안의 몇 번째 카드인지다 */
export type AskQuote = { question: string; askIndex: number };

/**
 * 답 글 안에서 `text` 가 답 꼴로 맞는 카드를 찾아 그 첫 질문 글을 낸다. 맞는 카드가 없으면 null 이다.
 * 카드가 여럿 맞으면 앞 카드다.
 */
export function askQuoteOf(answer: string, text: string): AskQuote | null {
  let askIndex = 0;
  for (const segment of splitAnswer(answer)) {
    if (segment.kind !== "ask") continue;
    if (recoverAnswers(segment.ask, text))
      return { question: segment.ask.questions[0].text, askIndex };
    askIndex++;
  }
  return null;
}

/**
 * 카드 상태를 정한다(open-ask-cards 설계 「화면」 의 상태 표). 답을 되찾은 카드는 답함이다. 답할 수 없는 자리(읽기 전용 대화,
 * 이전 버전, 흐르는 답)는 기한을 보지 않고 읽기 전용이다. 답할 수 있는 카드는 하루가 지나면 닫힌다.
 */
export function askCardState({
  answerable,
  expired,
  answered,
}: {
  answerable: boolean;
  expired: boolean;
  answered: string[][] | null;
}): "open" | "answered" | "closed" | "readonly" {
  if (answered) return "answered";
  if (!answerable) return "readonly";
  return expired ? "closed" : "open";
}
