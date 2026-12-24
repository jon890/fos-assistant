// 이미지 검사의 서비스 프로세스에 --require 로 넣어 힙을 재고, 출력에 비밀이 남는지 본다. 운영 이미지에는 넣지 않는다.
//
// 사용 힙에는 아직 치우지 않은 쓰레기가 섞여 GC 시점에 따라 같은 코드도 최대값이 몇 MiB 씩 달라진다.
// 그래서 GC 뒤에 남은 힙(live)으로 판정하고, 사용 힙의 최대값(used)은 참고로만 남긴다.
// 표본마다 GC 하면 서비스가 느려져 시간을 재는 검사가 흔들리므로, 사용 힙이 앞 최대 live 를 STEP_BYTES 넘게 웃돌 때만 GC 한다.
// 표본 시각의 live 가 앞 최대보다 STEP_BYTES 넘게 크면 놓치지 않는다. live 는 사용 힙보다 클 수 없기 때문이다.
"use strict";
const fs = require("node:fs");
const v8 = require("node:v8");
const vm = require("node:vm");

const STEP_BYTES = 4 * 1024 ** 2;
const SAMPLE_MS = 50;
const script = process.argv[1] ?? "";
const isService = script.endsWith("/browser-service/server.ts");

if (isService || script.endsWith("/browser-entrypoint.ts")) {
  for (const stream of [process.stdout, process.stderr]) {
    const write = stream.write.bind(stream);
    let tail = "";
    stream.write = (chunk, ...args) => {
      const text = tail + chunk.toString();
      if (
        /probe-private-|probe-display-(name|title|child)|Backspace|probe-dialog/.test(
          text,
        )
      )
        fs.writeFileSync("/tmp/probe-stream-leak", "1");
      tail = text.slice(-32);
      return write(chunk, ...args);
    };
  }
}

if (isService) {
  v8.setFlagsFromString("--expose-gc");
  const gc = vm.runInNewContext("gc");
  const file = "/tmp/probe-heap-" + process.pid;
  // live, used 는 최대값(바이트)이다. settled 는 SIGUSR2 를 받을 때마다 잰 live 의 목록이다.
  const heap = { live: 0, used: 0, settled: [] };
  const heapUsed = () => process.memoryUsage().heapUsed;
  const save = () => {
    fs.writeFileSync(file + ".new", JSON.stringify(heap));
    fs.renameSync(file + ".new", file);
  };
  const collect = () => {
    gc();
    const live = heapUsed();
    heap.live = Math.max(heap.live, live);
    return live;
  };
  setInterval(() => {
    const used = heapUsed();
    const grown = used > heap.live + STEP_BYTES;
    if (grown) collect();
    if (!grown && used <= heap.used) return;
    heap.used = Math.max(heap.used, used);
    save();
  }, SAMPLE_MS).unref();
  process.on("SIGUSR2", () => {
    heap.settled.push(collect());
    save();
  });
}
