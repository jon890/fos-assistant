"use client";

import { useEffect, useState } from "react";
import {
  AlertDialog,
  AlertDialogCancel,
  AlertDialogContent,
  AlertDialogDescription,
  AlertDialogFooter,
  AlertDialogHeader,
  AlertDialogTitle,
} from "@fos/shared/components/ui/alert-dialog.tsx";
import { Button } from "@fos/shared/components/ui/button.tsx";
import {
  deletePlaybook,
  readPlaybookFile,
  type PlaybookSite,
} from "../../lib/playbook-api.ts";

/** 고른 사이트의 공용 파일을 모두 지운다. 이름과 영향을 보이고 한 번 더 확인받는다. */
export function PlaybookDelete({
  site,
  disabled,
  onDeleted,
}: {
  site: PlaybookSite;
  disabled: boolean;
  onDeleted(): void;
}) {
  const [open, setOpen] = useState(false);
  return (
    <>
      <Button
        variant="outline"
        size="sm"
        className="mt-3 h-auto max-w-full whitespace-normal"
        disabled={disabled}
        onClick={() => setOpen(true)}
      >
        {site.title} 삭제
      </Button>
      {open ? (
        <DeleteDialog
          site={site}
          onCancel={() => setOpen(false)}
          onDeleted={onDeleted}
        />
      ) : null}
    </>
  );
}

function DeleteDialog({
  site,
  onCancel,
  onDeleted,
}: {
  site: PlaybookSite;
  onCancel(): void;
  onDeleted(): void;
}) {
  const [revisions, setRevisions] = useState<Record<string, number>>();
  const [busy, setBusy] = useState(false);
  const [error, setError] = useState<string>();

  // 창을 열 때의 버전으로 지운다. 확인하는 사이 다른 관리자가 고치면 서버가 막는다.
  useEffect(() => {
    const controller = new AbortController();
    void Promise.all(
      site.paths.map((path) =>
        readPlaybookFile(site.site, path, controller.signal),
      ),
    ).then((files) => {
      if (controller.signal.aborted) return;
      const found: Record<string, number> = {};
      for (const file of files) {
        if (!file.ok) {
          setError(file.message);
          return;
        }
        found[file.data.path] = file.data.revision;
      }
      setRevisions(found);
    });
    return () => controller.abort();
  }, [site]);

  async function confirm() {
    if (!revisions) return;
    setBusy(true);
    setError(undefined);
    const result = await deletePlaybook(site.site, revisions);
    if (result.ok) {
      onDeleted();
      return;
    }
    setBusy(false);
    // 버전이 달라졌을 수 있어 같은 버전으로 다시 보내지 않는다. 창을 다시 열면 새로 읽는다.
    setRevisions(undefined);
    setError(result.message);
  }

  return (
    <AlertDialog
      open
      onOpenChange={(open) => {
        if (!open && !busy) onCancel();
      }}
    >
      <AlertDialogContent>
        <AlertDialogHeader>
          <AlertDialogTitle>
            {site.title} 작업 지식을 삭제할까요?
          </AlertDialogTitle>
          <AlertDialogDescription asChild>
            <div className="space-y-2">
              <p>
                {site.site} 의 공용 파일 {site.paths.length}개를 모두 지워요.
              </p>
              <ul className="list-disc space-y-1 pl-5 text-left">
                <li>모든 사용자의 비서가 다음 실행부터 읽지 못해요.</li>
                <li>
                  이 화면에서 원문과 이력을 다시 볼 수 없어요. 다시 쓰려면 새로
                  등록해야 해요.
                </li>
                <li>사용자마다 남긴 내 설정과 열린 공용 제안은 남아요.</li>
              </ul>
            </div>
          </AlertDialogDescription>
        </AlertDialogHeader>
        {error ? (
          <p role="alert" className="text-sm text-destructive">
            {error}
          </p>
        ) : null}
        <AlertDialogFooter>
          <AlertDialogCancel asChild>
            <Button variant="outline" disabled={busy}>
              취소
            </Button>
          </AlertDialogCancel>
          <Button
            variant="destructive"
            disabled={!revisions}
            loading={busy}
            loadingText="삭제하는 중"
            onClick={() => void confirm()}
          >
            삭제
          </Button>
        </AlertDialogFooter>
      </AlertDialogContent>
    </AlertDialog>
  );
}
