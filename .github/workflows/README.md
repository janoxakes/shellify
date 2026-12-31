# .github/workflows

CI/CD workflow definitions.

| Workflow | Trigger | Purpose |
|---|---|---|
| `pull_request.yml` | Pull request open / synchronize | Runs detekt, lint, unit tests, screenshot verification, and architecture checks on every PR |
| `main.yml` | Push to `main` | Full check suite + release APK and AAB build + smoke test + instrumentation tests on an emulator |
| `release.yml` | Push of a `v*` tag | Signed release build (one APK per processor type, a universal APK and the AAB), changelog generation via git-cliff, GitHub Release creation |
| `upstream-release.yml` | Hourly schedule or manual dispatch | Merges each stable release from `smellouk/shellify` into `main` and tags it with the same version to start this fork's release workflow. When upstream adds an HTTP toggle, it restores upstream's HTTP guard before tagging. Requires the `RELEASE_TOKEN` secret. |

All workflows use the composite actions in [`../actions/`](../actions/) to avoid duplication.
