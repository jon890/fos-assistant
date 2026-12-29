"use client";

import { useId, useState } from "react";
import { Button } from "@/components/ui/button";
import {
  Dialog,
  DialogContent,
  DialogDescription,
  DialogFooter,
  DialogHeader,
  DialogTitle,
} from "@/components/ui/dialog";
import { Input } from "@/components/ui/input";
import { Label } from "@/components/ui/label";
import { Notice } from "@/components/ui/notice";
import { Switch } from "@/components/ui/switch";
import { seoulInputToIso } from "@/lib/attention";
import { createFollowUp, type FollowUpView } from "@/lib/follow-up-api";

/** `backend` 의 제목 칸 길이(`follow_up.title`)와 같다. */
const MAX_TITLE_CHARS = 200;

/** 제목과 서비스 시간대의 기한을 받아 할 일을 더한다. 저장하는 동안에는 창을 닫지 않는다. */
export function FollowUpDialog({
  open,
  onOpenChange,
  onSaved,
}: {
  open: boolean;
  onOpenChange(next: boolean): void;
  onSaved(saved: FollowUpView): void;
}) {
  const [saving, setSaving] = useState(false);

  function changeOpen(next: boolean) {
    if (saving) return;
    onOpenChange(next);
  }

  return (
    <Dialog open={open} onOpenChange={changeOpen}>
      <DialogContent showCloseButton={!saving}>
        <FollowUpForm
          saving={saving}
          onSavingChange={setSaving}
          onCancel={() => changeOpen(false)}
          onSaved={onSaved}
        />
      </DialogContent>
    </Dialog>
  );
}

function FollowUpForm({
  saving,
  onSavingChange,
  onCancel,
  onSaved,
}: {
  saving: boolean;
  onSavingChange(next: boolean): void;
  onCancel(): void;
  onSaved(saved: FollowUpView): void;
}) {
  const id = useId();
  const [title, setTitle] = useState("");
  const [due, setDue] = useState("");
  const [waiting, setWaiting] = useState(false);
  const [error, setError] = useState<string | null>(null);

  async function save(event: React.FormEvent<HTMLFormElement>) {
    event.preventDefault();
    const dueAt = seoulInputToIso(due);
    if (due !== "" && dueAt === null) {
      setError("기한을 날짜와 시각으로 넣어 주세요.");
      return;
    }
    onSavingChange(true);
    setError(null);
    const input = { title: title.trim(), dueAt, waiting };
    const result = await createFollowUp(input);
    onSavingChange(false);
    if (result.ok) onSaved(result.data);
    else setError(result.message);
  }

  return (
    <form onSubmit={(event) => void save(event)} className="grid gap-4">
      <DialogHeader>
        <DialogTitle>할 일 더하기</DialogTitle>
        <DialogDescription>
          기한과 기다리는 중은 넣지 않아도 돼요.
        </DialogDescription>
      </DialogHeader>
      <div className="grid gap-1.5">
        <Label htmlFor={`${id}-title`}>제목</Label>
        <Input
          id={`${id}-title`}
          value={title}
          maxLength={MAX_TITLE_CHARS}
          required
          disabled={saving}
          onChange={(event) => setTitle(event.target.value)}
        />
      </div>
      <div className="grid gap-1.5">
        <Label htmlFor={`${id}-due`}>기한</Label>
        <Input
          id={`${id}-due`}
          type="datetime-local"
          value={due}
          disabled={saving}
          onChange={(event) => setDue(event.target.value)}
        />
      </div>
      <div className="flex items-center justify-between gap-3">
        <Label htmlFor={`${id}-waiting`}>기다리는 중</Label>
        <Switch
          id={`${id}-waiting`}
          checked={waiting}
          disabled={saving}
          onCheckedChange={setWaiting}
        />
      </div>
      {error ? (
        <Notice variant="error" role="alert">
          {error}
        </Notice>
      ) : null}
      <DialogFooter>
        <Button
          type="button"
          variant="outline"
          disabled={saving}
          onClick={onCancel}
        >
          취소
        </Button>
        <Button
          type="submit"
          loading={saving}
          loadingText="저장하는 중…"
          disabled={title.trim() === ""}
        >
          저장
        </Button>
      </DialogFooter>
    </form>
  );
}
