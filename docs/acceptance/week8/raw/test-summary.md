# Week 8 automated regression summary

Executed: 2026-12-19 (Asia/Shanghai), before the final 2026-12-20 09:00 submission.

Environment: Windows, JDK 21, backend Maven, local MySQL 5.7, Docker image
`appforge-vue-builder:20.19.0`, Google Chrome 159 headless.

Command:

```powershell
$env:APPFORGE_DOCKER_TEST='true'
$env:APPFORGE_PAGE_CHECK_TEST='1'
$env:APPFORGE_PAGE_CHECK_CHROME='C:\Program Files\Google\Chrome\Application\chrome.exe'
mvn -q '-Dtest=GenerationLogSanitizerTest,GenerationErrorServiceTest,VueSelfHealerTest,VuePageCheckerTest,VueProjectRuntimeTest,Week7WorkspaceConsistencyTest,AppWorkspaceTest,VueProjectTest,ByokCredentialTest,AiCodeGeneratorServiceFactoryTest' test
```

Observed Surefire results:

| Test | Run | Fail | Error | Skip |
| --- | ---: | ---: | ---: | ---: |
| GenerationLogSanitizerTest | 3 | 0 | 0 | 0 |
| GenerationErrorServiceTest | 2 | 0 | 0 | 0 |
| VueSelfHealerTest | 13 | 0 | 0 | 0 |
| VuePageCheckerTest | 4 | 0 | 0 | 0 |
| VueProjectRuntimeTest | 2 | 0 | 0 | 1 (live-model test gated) |
| Week7WorkspaceConsistencyTest | 5 | 0 | 0 | 0 |
| AppWorkspaceTest | 25 | 0 | 0 | 0 |
| VueProjectTest | 20 | 0 | 0 | 0 |
| ByokCredentialTest | 13 | 0 | 0 | 0 |
| AiCodeGeneratorServiceFactoryTest | 5 | 0 | 0 | 0 |

`VueProjectRuntimeTest` printed `DOCKER_PHASE build RUNNING`, `DOCKER_PHASE build SUCCEEDED`,
and `PAGE_CHECK_VERIFIED`. Separately, `CoverTaskTest` ran 18 tests with no failure/error/skip.

Full raw Maven output: [backend-security-tests.log.txt](backend-security-tests.log.txt).
Surefire report for the cover tests is in the local `appforge-backend/target/surefire-reports`
directory; this file records the observed count.
