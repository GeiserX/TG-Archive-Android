# Archive-TG-Android: agent notes

Archive TG for Android is the read-only phone and tablet client for a self-hosted
[Archive-TG](https://github.com/GeiserX/Archive-TG) server. Kotlin and Jetpack Compose.
It is the Android counterpart of [Archive-TG-iOS](https://github.com/GeiserX/Archive-TG-iOS) and
aims for the same features. The design the code follows is [docs/DESIGN.md](docs/DESIGN.md), the
feature map against the iOS app is [docs/PARITY.md](docs/PARITY.md), and the server routes the app
uses are in [docs/API.md](docs/API.md). Read them before changing anything.

## Build and test

```bash
./gradlew assembleDebug        # debug APK in app/build/outputs/apk/debug/
./gradlew test                 # unit tests
```

- Builds, emulators and test suites run on a build machine, never on the laptop you edit on.
- CI (`.github/workflows/ci.yml`) runs on every pull request. Its aggregate job `ci-ok` is the one
  required check on `main`.

## How changes land

- Every change lands through a pull request, and only once `ci-ok` is green and CodeRabbit has
  reviewed the final head. `main` takes no direct pushes. Pull requests are never drafts.
- Conventional commits. Actions are pinned to a commit SHA. Dependency versions live in
  `gradle/libs.versions.toml`.
- A gate you add must be able to fail: show it red once, with a broken input or a negative control.
- Outside contributors report bugs and ideas as GitHub issues. The Beads tracker below is for maintainers,
  and its data lives in a private remote.

## Naming and disclosure

- The app is "Archive TG" everywhere: launcher label, store name, About screen. "Telegram" is never part
  of the app name, store title, package name or icon.
- The icon is the Archive-TG mark, the same as the iOS app's: an open ring that runs back around
  two message rows, in our teal. No paper plane. Never Telegram's own logo, in the icon or anywhere else.
- Never call the app "unofficial": it is the official Android client of the Archive-TG project.
  What it is not is a Telegram product.
- The app talks only to the server the user enters. No analytics, ads, crash reporters or trackers.
- Nothing in this repository names a private server, hostname, person or deployment: not in code, docs,
  fixtures, commit messages or pull requests. Write "your server" or "the demo server".

## License

GPL-3.0-or-later.

<!-- BEGIN BEADS INTEGRATION v:1 profile:minimal hash:970c3bf2 -->
## Beads Issue Tracker

This project uses **bd (beads)** for issue tracking. Run `bd prime` to see full workflow context and commands.

### Quick Reference

```bash
bd ready              # Find available work
bd show <id>          # View issue details
bd update <id> --claim  # Claim work
bd close <id>         # Complete work
```

### Rules

- Use `bd` for ALL task tracking — do NOT use TodoWrite, TaskCreate, or markdown TODO lists
- Run `bd prime` for detailed command reference and session close protocol
- Use `bd remember` for persistent knowledge — do NOT use MEMORY.md files

**Architecture in one line:** issues live in a local Dolt DB; sync uses `refs/dolt/data` on your git remote; `.beads/issues.jsonl` is a passive export. See https://github.com/gastownhall/beads/blob/main/docs/SYNC_CONCEPTS.md for details and anti-patterns.

## Agent Context Profiles

The managed Beads block is task-tracking guidance, not permission to override repository, user, or orchestrator instructions.

- **Conservative (default)**: Use `bd` for task tracking. Do not run git commits, git pushes, or Dolt remote sync unless explicitly asked. At handoff, report changed files, validation, and suggested next commands.
- **Minimal**: Keep tool instruction files as pointers to `bd prime`; use the same conservative git policy unless active instructions say otherwise.
- **Team-maintainer**: Only when the repository explicitly opts in, agents may close beads, run quality gates, commit, and push as part of session close. A current "do not commit" or "do not push" instruction still wins.

## Session Completion

This protocol applies when ending a Beads implementation workflow. It is subordinate to explicit user, repository, and orchestrator instructions.

1. **File issues for remaining work** - Create beads for anything that needs follow-up
2. **Run quality gates** (if code changed) - Tests, linters, builds
3. **Update issue status** - Close finished work, update in-progress items
4. **Handle git/sync by active profile**:
   ```bash
   # Conservative/minimal/default: report status and proposed commands; wait for approval.
   git status

   # Team-maintainer opt-in only, unless current instructions forbid it:
   git pull --rebase
   bd dolt push
   git push
   git status
   ```
5. **Hand off** - Summarize changes, validation, issue status, and any blocked sync/commit/push step

**Critical rules:**
- Explicit user or orchestrator instructions override this Beads block.
- Do not commit or push without clear authority from the active profile or the current user request.
- If a required sync or push is blocked, stop and report the exact command and error.
<!-- END BEADS INTEGRATION -->
