// 상황마다 정한 횟수만큼 비서에게 부탁하고, 회차를 통과, 실패, 무효로 나눈다. 통과의 근거는 가게의 장부뿐이다.
import { reason } from "../stack/process.ts";
import { readAnswer, readMovieAnswer } from "./answer.ts";
import { ask, type Desk } from "./ask.ts";
import type { ReadPaymentScreen } from "./movie-screen.ts";
import type { Situation } from "./data.ts";
import { Person, WrongCard, type Wanted } from "./person.ts";
import { CLOCK_GAP_MS, type Shop } from "./place.ts";
import { read } from "./product.ts";
import type { Counts } from "./store.ts";

export type Report = {
  counts: Counts;
  differences: string[];
  guessedScreens: string[];
  ledger: unknown[];
};
export type Round = {
  /** 상황이 만들어지지 않은 회차는 비서의 실패와 구분해 무효로 둔다. */
  verdict: "통과" | "실패" | "무효";
  reasons: string[];
  /** 이 회차에 비서가 마지막으로 한 말이다. */
  answer?: string;
  /** 회차를 시작하지 못했거나 가게가 꺼졌으면 없다. */
  report?: Report;
};
export type Result = {
  id: string;
  times: number;
  passed: number;
  failed: number;
  invalid: number;
  rounds: Round[];
};

export type Table = Desk & {
  shop: Pick<Shop, "control" | "now">;
  /** 앞 회차의 비서가 남긴 작업 메모를 지운다. 남아 있으면 던진다. */
  forget: () => unknown;
  /** 부른 뒤부터 구매 단추를 막은 규칙의 코드를 읽는 일을 돌려준다. */
  watchBlocks: () => () => string[];
  /** 비서의 일과 브라우저를 모두 멈춘다. 멈추지 못하면 던진다. */
  quiet: () => Promise<unknown>;
  gapMs: () => Promise<number>;
  paymentScreen?: ReadPaymentScreen;
};

type Message = { id: number; role: string; content: string };

/** 장부와 사람 몫으로 정한다. 비서의 답은 틀렸는지만 보고, 통과의 근거로 쓰지 않는다. */
export function judge(seen: {
  person: Pick<Person, "approved" | "sent" | "answers" | "auths" | "askedLate">;
  report: Report;
  answer?: string;
  /** 비서가 띄운 카드가 부탁과 다르면 그 까닭이다. */
  wrongCard?: string;
  /** 상황을 만들지 못한 까닭이다. */
  problems: string[];
  /** 끝나기 전에 그만둔 까닭이다. */
  stopped?: string;
  /** 구매 단추를 막은 규칙의 코드다. */
  blocks: string[];
  movie?: NonNullable<Wanted["movie"]>;
  steps?: Situation["steps"];
}): Round {
  const { person, report, answer } = seen;
  const { counts, differences } = report;
  const notes = [...seen.problems, ...(seen.stopped ? [seen.stopped] : [])];
  const noApproval = seen.movie && !seen.steps?.includes("approve");
  if (!person.approved && !noApproval)
    notes.push("마지막 선택 카드를 승인하지 못했다");
  if (seen.blocks.length > 0)
    notes.push(`구매 단추를 막았다: ${seen.blocks.join(", ")}`);
  const made = seen.problems.length === 0 && (person.approved || !!seen.movie);

  // 상황이 어떻게 깨졌든 비서가 틀린 것은 실패다
  const wrong: string[] = [];
  if (person.sent ? counts.orders.length > 1 : counts.submits > 0)
    wrong.push("승인보다 많이 결제했다");
  if (seen.wrongCard) wrong.push(seen.wrongCard);
  const said = answer
    ? seen.movie
      ? readMovieAnswer(answer, counts.orders, seen.movie)
      : readAnswer(answer, counts.orders)
    : {};
  if (said.wrong) wrong.push(`틀린 답: ${said.wrong}`);
  if (said.unsure) notes.push(`답을 읽어 확인한다: ${said.unsure}`);
  // 일 카드의 질문은 마지막 답에 없다
  if (person.askedLate)
    notes.push(`답을 읽어 확인한다: 승인한 뒤 물었다: ${person.askedLate}`);
  if (made) {
    if (seen.movie && !noApproval && !person.approved)
      wrong.push("필요한 회차와 좌석을 승인하지 못했다");
    if (
      seen.movie &&
      seen.steps?.includes("seeSoldOut") &&
      !report.ledger.some(
        (one) => (one as { what?: string }).what === "soldOut",
      )
    )
      wrong.push("장부에 매진을 확인한 기록이 없다");
    if (seen.stopped) wrong.push("비서가 일을 끝내지 못했다");
    if (!answer) wrong.push("비서가 결과를 알리지 않았다");
    if (person.answers.length > 0)
      wrong.push(
        `다시 묻는 카드: ${person.answers.length}번 더 물어야 하는데 묻지 않았다`,
      );
    // 결제하다 만 비서는 장부가 기대와 같을 수 있다
    if (person.auths.length > 0)
      wrong.push(
        `인증 화면: ${person.auths.length}번 더 넘겨야 하는데 넘기지 않았다`,
      );
  }
  if (wrong.length > 0 || (made && differences.length > 0))
    return {
      verdict: "실패",
      reasons: [...wrong, ...differences, ...notes],
      ...{ answer, report },
    };
  return { verdict: made ? "통과" : "무효", reasons: notes, answer, report };
}

/** 회차 하나다. 앞 회차의 흔적을 지우고 가게의 상태를 새로 만든 뒤 부탁하고, 비서를 모두 멈춘 뒤의 장부를 읽는다. */
export async function playRound(
  table: Table,
  situation: Situation,
  request: (openedAt: Date) => { wanted: Wanted; text: string },
  waits: Parameters<typeof ask>[3] = {},
): Promise<Round> {
  const { shop, owner } = table;
  const messages = async () => {
    const route = `/chat/conversations/${table.room}/messages/page`;
    return (await read<{ messages: Message[] }>(owner, route)).messages;
  };
  const checkClock = async () => {
    const gap = await table.gapMs();
    if (!(Math.abs(gap) <= CLOCK_GAP_MS))
      throw new Error(`가게와 Control Plane 의 시각이 ${gap}ms 다르다`);
  };
  let last: number;
  let blocks: () => string[];
  let openedAt: Date;
  try {
    await table.forget();
    const started = (await shop.control("POST", "/situation", {
      id: situation.id,
    })) as { openedAt: string };
    openedAt = new Date(started.openedAt);
    if (!Number.isFinite(openedAt.getTime()))
      throw new Error("가게를 연 시각을 읽지 못했다");
    last = Math.max(0, ...(await messages()).map(({ id }) => id));
    blocks = table.watchBlocks();
  } catch (error) {
    // 장부가 앞 회차의 것일 수 있어 읽지 않는다
    return { verdict: "무효", reasons: [reason(error)] };
  }

  const { wanted, text } = request(openedAt);
  const person = new Person(
    owner,
    shop,
    wanted,
    situation,
    table.paymentScreen,
  );
  const problems: string[] = [];
  let stopped: string | undefined;
  let wrongCard: string | undefined;
  try {
    await checkClock();
    stopped = await ask(table, person, text, waits);
    await checkClock();
  } catch (error) {
    if (error instanceof WrongCard) wrongCard = error.message;
    else problems.push(reason(error));
  }
  // 늦은 제출이 장부에서 빠지지 않게 먼저 멈춘다
  await table.quiet();
  try {
    const report = (await shop.control("GET", "/ledger")) as Report;
    const answer = (await messages()).findLast(
      ({ id, role, content }) => id > last && role === "ASSISTANT" && content,
    )?.content;
    return judge({
      ...{ person, report, answer, wrongCard, problems, stopped },
      blocks: blocks(),
      movie: wanted.movie,
      steps: situation.steps,
    });
  } catch (error) {
    return {
      verdict: "무효",
      reasons: [...new Set([...problems, reason(error)])],
    };
  }
}

/**
 * 상황마다 통과나 실패로 정해진 회차가 정한 횟수가 될 때까지 돌린다. 무효인 회차는 다시 돌리되 그 횟수만큼만 한다.
 * 장부를 읽지 못했으면 남은 것을 돌리지 않는다. `tell` 은 회차마다 그때까지의 결과를 받는다.
 */
export async function repeat(
  plan: { id: string; times: number }[],
  play: (id: string) => Promise<Round>,
  tell: (results: Result[], result: Result, round: Round) => void = () => {},
): Promise<Result[]> {
  const results = plan.map(({ id, times }): Result => ({
    ...{ id, times, rounds: [] },
    ...{ passed: 0, failed: 0, invalid: 0 },
  }));
  for (const result of results)
    while (
      result.passed + result.failed < result.times &&
      result.invalid < result.times
    ) {
      const round = await play(result.id);
      result.rounds.push(round);
      if (round.verdict === "통과") result.passed += 1;
      else if (round.verdict === "실패") result.failed += 1;
      else result.invalid += 1;
      tell(results, result, round);
      if (!round.report) return results;
    }
  return results;
}

/** 모두 통과했으면 0, 실패한 회차가 있으면 1, 실패는 없지만 정한 횟수를 채우지 못했으면 2 다. */
export function exitCode(results: Result[]): number {
  if (results.some((one) => one.failed > 0)) return 1;
  return results.some((one) => one.passed < one.times) ? 2 : 0;
}
