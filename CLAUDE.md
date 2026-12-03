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

## Workflow

- Work on `dev`; ship via PR `dev` → `main` (protected: validate, static-analysis, lint, test, build).
- Before pushing run `scripts/ci/check-local.sh --all`.
- Release = tag `vX.Y.Z` on `main`; CI builds, signs and publishes the GitHub Release (see `docs/CI.md`).
- Never commit signing material or credentials (see `.gitignore`, enforced by CI + gitleaks).
