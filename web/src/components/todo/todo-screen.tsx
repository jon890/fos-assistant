"use client";

import { FollowUpDropNoticeProvider } from "@/components/chat/follow-up-drop-notice";
import { cn } from "cn";
import { useRouter } from "next/navigation";
import { useCallback, useState } from "react";
import { Tabs, TabsContent, TabsList, TabsTrigger } from "@/components/ui/tabs";
import { PageFrame } from "@/components/ui/page-frame";
import { RecommendList } from "@/components/use-cases/use-case-list";
import { PAGE_HEADS } from "@/lib/page-head";
import { todoTabHref, todoTabOf, type TodoTab } from "@/lib/todo-tab";
import { TaskList } from "@/components/task/task-list";
import { WorkBoard } from "./work-board";

/**
 * 메인 내비게이션 「할 일」 화면이다(task-catalog spec REQ30, REQ32, design 「할 일 화면의 두 탭(PR9)」). 「진행 상황」 은 대기, 진행 중,
 * 완료 세 열의 작업 보드(work-tree 스펙 REQ5)와 그 아래 예약 묶음이고, 「추천」 은 비서의 제안과 템플릿 목록이다.
 *
 * <p>고른 탭은 주소 질의에 남겨, 「추천」 에서 대화로 갔다가 뒤로 가기로 돌아오면 「추천」 이 열린다. 보드는 탭과 상관없이 늘 붙어 있어
 * 「진행 상황」 이름 옆에 대기 열의 수를 보인다. 「추천」 목록은 그 탭이 처음 열릴 때 붙어 그때 제안 준비 요청이 한 번 간다.
 */
export function TodoScreen({
  tab,
  openTasks = false,
}: {
  tab: TodoTab;
  /** 예약 목록의 주소(`/tasks`)로 열었다. 예약 묶음이 보이는 자리로 옮긴다 */
  openTasks?: boolean;
}) {
  const router = useRouter();
  // 누른 탭을 주소가 따라올 때까지 쥔다. 빠르게 바꿔도 마지막에 누른 탭이 보이고, 주소가 따라오면 주소가 정한다.
  const [pending, setPending] = useState<TodoTab | null>(null);
  if (pending !== null && pending === tab) setPending(null);
  const selected = pending ?? tab;
  const [recommendOpened, setRecommendOpened] = useState(tab === "recommend");
  if (selected === "recommend" && !recommendOpened) setRecommendOpened(true);
  const [waiting, setWaiting] = useState<number | null>(null);

  const [boardSettled, setBoardSettled] = useState(false);
  const onBoardSettled = useCallback(() => setBoardSettled(true), []);

  function select(value: string) {
    const next = todoTabOf(value);
    setPending(next);
    router.replace(todoTabHref(next), { scroll: false });
  }

  return (
    <PageFrame
      title={PAGE_HEADS.todo.title}
      description={PAGE_HEADS.todo.description}
    >
      <Tabs value={selected} onValueChange={select}>
        {/* 글자를 키워 두 탭이 한 줄에 들지 않으면 「추천」 이 아래 줄로 내려간다. */}
        <TabsList aria-label="할 일 보기" className="flex-wrap">
          <TabsTrigger value="progress" data-testid="todo-tab-progress">
            진행 상황
            {/* 수가 늦게 와도 탭 폭이 바뀌어 「추천」 이 밀리지 않게 자리를 늘 잡는다(rule-61). */}
            <span
              data-testid={waiting ? "todo-waiting-count" : undefined}
              aria-hidden={waiting ? undefined : true}
              className={cn(
                "min-w-5 rounded-full px-1.5 text-center text-xs leading-5",
                waiting ? "bg-primary text-primary-foreground" : "invisible",
              )}
            >
              {waiting ? (
                <>
                  <span className="sr-only">대기 </span>
                  {waiting}
                  <span className="sr-only">건</span>
                </>
              ) : null}
            </span>
          </TabsTrigger>
          <TabsTrigger value="recommend" data-testid="todo-tab-recommend">
            추천
          </TabsTrigger>
        </TabsList>
        <TabsContent value="progress" forceMount>
          <FollowUpDropNoticeProvider>
            <WorkBoard onWaitingCount={setWaiting} onSettled={onBoardSettled} />
          </FollowUpDropNoticeProvider>
          <div className="mt-8">
            <TaskList opened={openTasks} ready={boardSettled} />
          </div>
        </TabsContent>
        <TabsContent value="recommend" forceMount>
          {recommendOpened ? <RecommendList /> : null}
        </TabsContent>
      </Tabs>
    </PageFrame>
  );
}
