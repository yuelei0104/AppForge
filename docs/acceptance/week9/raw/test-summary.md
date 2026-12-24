# Week 9 stability and P0 re-acceptance summary

Executed 2026-12-21 (Asia/Shanghai).

| Test | Result | Notes |
| --- | --- | --- |
| VuePageCheckerTest | 4 run / 0 fail / 0 skip | Real Chrome 159 with CSP, allowlist proxy, canary, and Windows Job Object limits |
| VueProjectRuntimeTest | 2 run / 0 fail / 1 skip | Real Docker build and Chrome page check; live-model case is gated |
| CoverChromeTest (native) | 2 run / 0 fail / 1 skip | Real Chrome CLI screenshot; project-dist case requires its env and was run separately |
| CoverChromeTest (built Vue project) | 1 run / 0 fail / 0 skip | `target/vue-runtime-evidence/dist` |
| CoverTaskTest | 18 run / 0 fail / 0 skip | Cover task policy and transaction regression |
| CoverWorkerTest | 3 run / 0 fail / 0 skip | Cover worker regression |

Real process tests:

- Backend 1 on `127.0.0.1:8123`, backend 2 on `127.0.0.1:8124` with the same MySQL schema and workspace root.
- Cross-instance cancel: stop request sent to backend 1 while backend 2 was generating; backend 2 SSE reported `event:stopped`, final DB status `STOPPED`, version unchanged.
- Kill/restart recovery: backend 2 JVM was force-killed after claim; after the 3-second lease window, backend 1 claimed the new task, and the final status was `SUCCEEDED` at version 5. Versions 1–3 export hashes compared equal to the Week 8 evidence.

Surefire reports are in this directory. Raw SSE/token observations are in the adjacent files.
