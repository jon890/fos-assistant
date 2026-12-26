/**
 * 예약 작업의 서버 라우트를 부른다. 응답을 읽고 실패를 문구로 바꾸는 일은 부르는 쪽이 한다.
 */

import type { TaskRequest, UpdateTaskRequest } from "@/lib/task";

const JSON_HEADERS = { "Content-Type": "application/json" };

function taskPath(id: string): string {
  return `/api/tasks/${id}`;
}

export function fetchTasks(): Promise<Response> {
  return fetch("/api/tasks", { cache: "no-store" });
}

export function fetchTask(id: string): Promise<Response> {
  return fetch(taskPath(id), { cache: "no-store" });
}

export function createTask(body: TaskRequest): Promise<Response> {
  return fetch("/api/tasks", {
    method: "POST",
    headers: JSON_HEADERS,
    body: JSON.stringify(body),
  });
}

export function updateTask(
  id: string,
  body: UpdateTaskRequest,
): Promise<Response> {
  return fetch(taskPath(id), {
    method: "PUT",
    headers: JSON_HEADERS,
    body: JSON.stringify(body),
  });
}

export function pauseTask(id: string): Promise<Response> {
  return fetch(`${taskPath(id)}/pause`, { method: "POST" });
}

export function resumeTask(id: string): Promise<Response> {
  return fetch(`${taskPath(id)}/resume`, { method: "POST" });
}

/** 예정 시각을 기다리지 않고 한 번 돌린다. */
export function runTaskNow(id: string): Promise<Response> {
  return fetch(`${taskPath(id)}/runs`, { method: "POST" });
}

export function deleteTask(id: string): Promise<Response> {
  return fetch(taskPath(id), { method: "DELETE" });
}

/** 최근 실행을 예정 시각의 역순으로 읽는다. */
export function fetchTaskRuns(id: string, limit: number): Promise<Response> {
  return fetch(`${taskPath(id)}/runs?limit=${limit}`, { cache: "no-store" });
}

/** 발화 하나가 바깥 서비스에 한 일을 부른 순으로 읽는다. */
export function fetchRunWrites(runId: string): Promise<Response> {
  return fetch(`/api/tasks/runs/${runId}/writes`, { cache: "no-store" });
}
