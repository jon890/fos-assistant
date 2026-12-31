"use client";

import { useState } from "react";
import { Markdown } from "@fos/shared/components/chat/markdown.tsx";
import { describeFailure } from "@/components/error-message";
import { Button } from "@/components/ui/button";
import { Notice } from "@/components/ui/notice";
import { updateTask } from "@/lib/task-api";
import type { TaskView } from "@/lib/task";

/**
 * 저장한 지시를 읽는 자리다. 고치는 칸은 폼이 원문 그대로 갖는다.
 *
 * <p>비서가 적은 지시를 사용자가 아직 확인하지 않았으면 확인을 받는다(scheduled-write-permission 설계 「사용자가 정한 지시」). 그때는
 * 마크다운으로 그리지 않고 원문 전체를 보인다. 주석이나 링크 주소처럼 그리면 사라지는 글까지 보고 확인하게 하려는 것이다.
 * 묻지 않고 줄을 더하는 시트를 정한 작업이면 지시와 함께 보여, 지시를 확인할 때 그 시트가 맞는지도 보게 한다.
 * 사용자가 대화에서 직접 쓴 글이 근거로 있으면 부탁한 일은 이미 하므로, 경고하지 않고 작은 글씨로 알린다.
 */
export function TaskInstruction({
  task,
  onConfirmed,
}: {
  task: TaskView;
  onConfirmed(saved: TaskView): void;
}) {
  const [confirming, setConfirming] = useState(false);
  const [confirmed, setConfirmed] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function confirm() {
    if (confirming) return;
    setConfirming(true);
    setError(null);
    try {
      // 확인만 하고 다른 칸은 바꾸지 않는다. 지문도 화면에 보인 작업의 것이라 그사이 지시가 바뀌었으면 서버가 거절한다.
      const response = await updateTask(task.id, {
        title: task.title,
        instruction: task.instruction,
        schedule: {
          type: task.schedule.type,
          cron: task.schedule.cron ?? undefined,
          fireAt: task.schedule.fireAt ?? undefined,
          endDate: task.schedule.endDate,
        },
        conversationMode: task.conversationMode,
        missedPolicy: task.missedPolicy,
        notify: task.notify,
        modelTier: task.modelTier,
        baseHash: task.contentHash,
        confirmInstruction: true,
      });
      if (!response.ok) {
        setError(await describeFailure(response));
        return;
      }
      setConfirmed(true);
      onConfirmed((await response.json()) as TaskView);
    } catch {
      setError("지시를 확인하지 못했어요. 잠시 뒤 다시 시도해 주세요.");
    } finally {
      setConfirming(false);
    }
  }

  const confirmButton = (
    <Button
      type="button"
      variant="outline"
      size="sm"
      className="mt-2 text-foreground"
      loading={confirming}
      loadingText="확인하는 중"
      onClick={() => void confirm()}
    >
      이대로 하기
    </Button>
  );

  return (
    <section data-testid="task-instruction-view" className="mb-8">
      <h2 className="mb-2 text-base font-semibold">지금 지시</h2>
      <div className="rounded-lg border border-border bg-card px-4 py-3">
        {task.instructionUnconfirmed ? (
          <p
            data-testid="task-instruction-source"
            className="text-sm wrap-anywhere whitespace-pre-wrap"
          >
            {task.instruction}
          </p>
        ) : (
          <Markdown density="compact">{task.instruction}</Markdown>
        )}
      </div>
      {task.writeTarget ? (
        <dl
          data-testid="task-write-target"
          className="mt-2 rounded-lg border border-border bg-card px-4 py-3 text-sm wrap-anywhere"
        >
          <dt className="font-medium">묻지 않고 줄을 더하는 시트</dt>
          <dd className="mt-1">
            {task.writeTarget.title} · {task.writeTarget.tab} 탭
          </dd>
          <dd className="mt-1 text-xs text-muted-foreground">
            시트 번호 {task.writeTarget.id}. 이 번호가 아닌 시트에는 쓰지
            않아요. 바꾸려면 대화에서 말해 주세요.
          </dd>
          {task.writeTarget.link ? (
            <dd className="mt-1">
              <a
                href={task.writeTarget.link}
                target="_blank"
                rel="noopener noreferrer"
                className="underline underline-offset-4"
              >
                시트 열어서 확인하기
              </a>
            </dd>
          ) : null}
        </dl>
      ) : null}
      {task.instructionFromRequest ? (
        <div data-testid="task-instruction-confirm-hint" className="mt-2">
          <p className="text-xs text-muted-foreground">
            직접 부탁한 일 가운데 되돌릴 수 있는 것은 묻지 않고 해요. 확인하면
            지시에 적힌 다른 일도 그렇게 해요.
          </p>
          {confirmButton}
        </div>
      ) : task.instructionUnconfirmed ? (
        <Notice
          variant="warning"
          data-testid="task-instruction-confirm"
          className="mt-2"
        >
          <p>비서가 적은 지시예요. 이대로 할까요?</p>
          <p className="mt-1">
            확인하면 지시에 적힌 일 가운데 되돌릴 수 있는 것은 묻지 않고 해요.
            그 전에는 바깥 서비스를 읽기만 해요. 다르게 하려면 아래에서 지시를
            고쳐 저장해 주세요.
          </p>
          {confirmButton}
        </Notice>
      ) : confirmed ? (
        <p role="status" className="mt-2 text-sm text-muted-foreground">
          지시를 확인했어요.
        </p>
      ) : null}
      {error ? (
        <Notice variant="error" role="alert" className="mt-2">
          {error}
        </Notice>
      ) : null}
    </section>
  );
}
