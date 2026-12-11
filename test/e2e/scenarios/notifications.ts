/**
 * 사용자의 알림이 생기고 목록, 읽음, 사용자 단위 SSE 로 알려지는지 전체 흐름으로 본다.
 *
 * <p>알림은 한 번 도는 예약 작업의 발화가 끝났다는 알림으로 만든다. 앞 시나리오가 남긴 알림이 있을 수 있어 수를 세지 않고 이
 * 시나리오가 만든 줄을 찾아 본다. 끝에서 만든 작업을 지운다.
 */
import {
  call,
  expect,
  expectStatus,
  fail,
  step,
  type Context,
  type Scenario,
} from "../harness.ts";
import { serviceLocalDateTime } from "../../../web/packages/shared/src/lib/service-time.ts";
import { readEventStream } from "../../../web/src/lib/stream.ts";

type NotificationView = {
  id: string;
  kind: string;
  title: string;
  body: string;
  targetType: string | null;
  targetId: string | null;
  createdAt: string;
  readAt: string | null;
};
type NotificationPageView = {
  items: NotificationView[];
  nextCursor: string | null;
  unreadCount: number;
};
type NotificationEvent = {
  type: string;
  notificationId?: string;
  unreadCount: number;
};

const SSE_TIMEOUT_MS = 10_000;

type TaskView = { id: string };
type TaskRunView = { status: string; conversationId: string | null };

/** 지금부터 몇 초 뒤의 서비스 시간대의 시각을 시간대 없는 날짜와 시각(초까지)으로 쓴다. */
function serviceLocalDateTimeAfter(seconds: number): string {
  return serviceLocalDateTime(
    new Date(Math.ceil((Date.now() + seconds * 1000) / 1000) * 1000),
  );
}

/**
 * 한 번 도는 예약 작업을 만들어 그 발화가 끝나게 하고, 끝난 알림이 가리키는 대화를 돌려준다. 작업 번호는 지울 수 있게 `taskIds` 에 남긴다.
 * 쓰기 도구의 승인 요청은 더 이상 만들어지지 않아(쓰기는 카드 없이 실행한다) 알림 하나를 만드는 가장 가까운 경로로 쓴다.
 */
async function finishedScheduledRun(
  context: Context,
  title: string,
  taskIds: string[],
): Promise<{ title: string; conversationId: string }> {
  const token = context.tokens.dad;
  const created = expectStatus(
    await call(context, "/tasks", {
      method: "POST",
      token,
      body: {
        title,
        instruction: "알림 시험 작업이에요",
        schedule: { type: "ONCE", fireAt: serviceLocalDateTimeAfter(3) },
      },
    }),
    200,
    "작업 만들기",
  ).json<TaskView>();
  taskIds.push(created.id);
  const deadline = Date.now() + 60_000;
  while (Date.now() < deadline) {
    const runs = expectStatus(
      await call(context, `/tasks/${created.id}/runs`, { token }),
      200,
      "발화 기록",
    ).json<TaskRunView[]>();
    const ended = runs.find(
      (run) => run.status !== "QUEUED" && run.status !== "RUNNING",
    );
    if (ended !== undefined) {
      expect(
        ended.status === "SUCCEEDED" && ended.conversationId !== null,
        `발화가 성공하지 않았다: ${JSON.stringify(ended)}`,
      );
      return { title, conversationId: ended.conversationId! };
    }
    await new Promise((resolve) => setTimeout(resolve, 200));
  }
  fail("예약 발화가 끝나지 않았다");
}

async function notificationsOf(
  context: Context,
): Promise<NotificationPageView> {
  return expectStatus(
    await call(context, "/notifications?limit=100", {
      token: context.tokens.dad,
    }),
    200,
    "알림 목록",
  ).json<NotificationPageView>();
}

/** 알림 SSE 를 열어 둔다. 받은 사건을 차례로 모으고, 닫으면 읽기를 멈춘다. */
async function openNotificationStream(
  context: Context,
): Promise<{ events: NotificationEvent[]; close: () => Promise<void> }> {
  const controller = new AbortController();
  const response = await fetch(`${context.api}/notifications/events`, {
    headers: { Authorization: `Bearer ${context.tokens.dad}` },
    signal: controller.signal,
  });
  expect(
    response.status === 200,
    `알림 SSE 를 열지 못했다: ${response.status}`,
  );
  expect(
    (response.headers.get("content-type") ?? "").startsWith(
      "text/event-stream",
    ),
    `알림 SSE 의 Content-Type 이 다르다: ${response.headers.get("content-type")}`,
  );
  const events: NotificationEvent[] = [];
  const reading = readEventStream<NotificationEvent>(response, (event) => {
    events.push(event);
  }).catch(() => undefined);
  return {
    events,
    async close() {
      controller.abort();
      await reading;
    },
  };
}

export const notificationsScenario: Scenario = {
  name: "알림",

  async run(context) {
    const taskIds: string[] = [];
    let stream:
      | { events: NotificationEvent[]; close: () => Promise<void> }
      | undefined;
    try {
      step(
        "예약 발화가 끝나면 그 사용자의 알림 목록에 그 대화를 가리키는 TASK_SUCCEEDED 가 생긴다",
      );
      const first = await finishedScheduledRun(
        context,
        `알림 시험 ${Date.now().toString(36)}`,
        taskIds,
      );
      const firstConversation = first.conversationId;
      const listed = await notificationsOf(context);
      const requested = listed.items.find(
        (item) =>
          item.kind === "TASK_SUCCEEDED" && item.targetId === firstConversation,
      );
      expect(
        requested !== undefined,
        `그 대화의 TASK_SUCCEEDED 알림이 없다: ${JSON.stringify(listed.items.slice(0, 5))}`,
      );
      expect(
        requested!.targetType === "CONVERSATION" &&
          requested!.readAt === null &&
          requested!.title === `「${first.title}」 실행을 마쳤어요` &&
          requested!.body === "",
        `알림 칸이 다르다: ${JSON.stringify(requested)}`,
      );
      expect(
        listed.unreadCount >= 1,
        `읽지 않은 수가 0 이다: ${JSON.stringify(listed)}`,
      );

      step("다른 사용자는 그 알림을 읽음으로 표시하지 못한다");
      const foreign = expectStatus(
        await call(context, `/notifications/${requested!.id}/read`, {
          method: "POST",
          token: context.tokens.kid,
        }),
        404,
        "다른 사용자의 읽음 표시",
      );
      expect(
        foreign.json<{ code: string }>().code === "NOTIFICATION_NOT_FOUND",
        `오류 코드가 다르다\n${foreign.body}`,
      );
      const untouched = (await notificationsOf(context)).items.find(
        (item) => item.id === requested!.id,
      );
      expect(
        untouched?.readAt === null,
        `남이 읽음으로 표시한 것이 반영됐다: ${JSON.stringify(untouched)}`,
      );

      step("모두 읽음 뒤 읽지 않은 수가 0 이다");
      const readAll = expectStatus(
        await call(context, "/notifications/read-all", {
          method: "POST",
          token: context.tokens.dad,
        }),
        200,
        "모두 읽음",
      ).json<{ unreadCount: number }>();
      expect(
        readAll.unreadCount === 0,
        `모두 읽음의 응답이 0 이 아니다: ${JSON.stringify(readAll)}`,
      );
      const afterReadAll = (await notificationsOf(context)).items.find(
        (item) => item.id === requested!.id,
      );
      expect(
        afterReadAll?.readAt !== null,
        `모두 읽음 뒤에도 그 알림을 읽지 않았다: ${JSON.stringify(afterReadAll)}`,
      );

      step(
        "알림 SSE 를 열어 둔 채 예약 발화를 하나 더 끝내면 그 알림의 created 사건을 받는다",
      );
      stream = await openNotificationStream(context);
      const secondConversation = (
        await finishedScheduledRun(
          context,
          `알림 시험 ${Date.now().toString(36)}b`,
          taskIds,
        )
      ).conversationId;
      // 다른 알림의 사건이 먼저 올 수 있다. 받은 번호를 목록에서 찾아 대조한다.
      const deadline = Date.now() + SSE_TIMEOUT_MS;
      let matched: NotificationView | undefined;
      while (matched === undefined && Date.now() < deadline) {
        const createdIds = stream.events
          .filter(
            (event) =>
              event.type === "created" && event.notificationId !== undefined,
          )
          .map((event) => event.notificationId!);
        if (createdIds.length > 0) {
          const items = (await notificationsOf(context)).items;
          matched = items.find(
            (item) =>
              createdIds.includes(item.id) &&
              item.kind === "TASK_SUCCEEDED" &&
              item.targetId === secondConversation,
          );
        }
        if (matched === undefined)
          await new Promise((resolve) => setTimeout(resolve, 100));
      }
      if (matched === undefined) {
        fail(
          `${SSE_TIMEOUT_MS / 1000}초 안에 새 알림의 created 사건이 오지 않았다: ${JSON.stringify(stream.events)}`,
        );
      }
      const createdEvent = stream.events.find(
        (event) => event.notificationId === matched!.id,
      )!;
      expect(
        createdEvent.unreadCount >= 1,
        `created 사건의 읽지 않은 수가 0 이다: ${JSON.stringify(createdEvent)}`,
      );
    } catch (error) {
      throw error;
    } finally {
      // 어디서 실패해도 SSE 를 닫고 만든 작업을 지운다. 정리가 실패해도 원래 실패를 가리지 않는다.
      await stream?.close();
      for (const id of taskIds) {
        await call(context, `/tasks/${id}`, {
          method: "DELETE",
          token: context.tokens.dad,
        }).catch(() => undefined);
      }
    }
  },
};
