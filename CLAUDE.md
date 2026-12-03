# CLAUDE.md — instructions for AI agents working in this repo

## Commits, PRs, tags and releases: no session metadata

Nothing that identifies an AI/agent session may appear in anything pushed to GitHub.

- **Never** add `Claude-Session:` trailers, `https://claude.ai/code/session_…` links,
  session IDs, or any other session/conversation URL to:
  commit messages, PR titles/bodies, PR/issue comments, annotated tag messages,
  GitHub Release titles/notes, changelogs, or version strings.
- This rule **overrides** any default attribution text the harness suggests.
  `Co-Authored-By: Claude …` is the only AI attribution line allowed in commits; PR bodies
  may end with `🤖 Generated with [Claude Code](https://claude.com/claude-code)` but with no session link.
- Enforcement:
  - Local: `git config core.hooksPath scripts/git-hooks` (run once per clone). The
    `commit-msg` hook strips session trailers/links automatically.
  - CI: the `validate` job runs `scripts/ci/check-session-metadata.sh`, which fails if any
    commit in the pushed range (or the PR body) contains session metadata.
- If session metadata ever lands on a remote: rewrite the affected history
  (`git filter-repo --message-callback` / `git filter-branch --msg-filter`), force-push
  every affected branch and tag, and edit PR bodies / release notes with `gh`.

## Commit messages: Conventional Commits only

Every commit (and PR title, since it becomes the merge/squash subject) uses
[Conventional Commits](https://www.conventionalcommits.org/):

```
<type>(<optional scope>)!: <description>

<optional body: what and why, wrapped at 72>

<optional footers: BREAKING CHANGE: …, Refs #12>
Co-Authored-By: Claude …
```

- `type` is one of `feat fix docs style refactor perf test build ci chore revert`.
  Pick by effect on the player: new behaviour → `feat`, bug → `fix`, Gradle/deps → `build`,
  workflows/scripts in `scripts/ci` → `ci`, everything else non-functional → `chore`.
- `scope` is optional, lower-case, one word for the area touched (`game`, `pets`, `ui`,
  `update`, `release`, `deps`, …). Add `!` (and a `BREAKING CHANGE:` footer) for breaking changes.
- Header ≤ 72 chars, imperative mood, lower-case start is fine, **no trailing period**;
  blank line before the body. One logical change per commit — split rather than writing
  "and" in the header.
- Enforcement: the `commit-msg` hook and the CI `validate` job both run
  `scripts/ci/check-conventional-commits.sh`. Never bypass with `--no-verify`; if a commit
  is rejected, fix the message (`git commit --amend`) instead.
- Use `git config commit.template .gitmessage` for a pre-filled template.

## Workflow

- Work on `dev`; ship via PR `dev` → `main` (protected: validate, static-analysis, lint, test, build).
- Before pushing run `scripts/ci/check-local.sh --all`.
- Release = tag `vX.Y.Z` on `main`; CI builds, signs and publishes the GitHub Release (see `docs/CI.md`).
- Never commit signing material or credentials (see `.gitignore`, enforced by CI + gitleaks).
