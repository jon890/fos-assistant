// 허용하지 않은 자리에서 Chromium 과 브라우저 서비스에 닿지 못하는지 확인한다.

// 기존 중계 포트와 Chromium 은 밖에서 연결할 수 없다. 서비스는 backend 주소에서만 받는다.
export const DENIED = String.raw`
import net from "node:net";
const address = process.env.PROBE_ADDRESS, port = Number(process.env.PROBE_PORT);
for (const target of [port,port+1]) {
  const accepted = await new Promise(resolve => {
    const socket = net.connect({ host: address, port: target, timeout: 2000 });
    socket.once("connect", () => { socket.destroy(); resolve(true); });
    socket.once("error", () => resolve(false));
    socket.once("timeout", () => { socket.destroy(); resolve(false); });
  });
  if (accepted) throw new Error("CDP was exposed");
}
console.log("external_cdp: rejected");
if (process.env.PROBE_BACKEND) process.exit(0);
let serviceAccepted = true;
try {
  await fetch("http://" + address + ":" + (port + 2) + "/v1/ready", { signal: AbortSignal.timeout(3000) });
} catch {
  serviceAccepted = false;
}
if (serviceAccepted) throw new Error("peer service was accepted");
console.log("peer_service: rejected");
`;
