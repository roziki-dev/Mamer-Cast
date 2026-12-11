---
trigger: always_on
---

# Git Branching & Commit Rules

1. **NEVER commit or push directly to `main`.**
   - `main` is strictly release-only and must only be updated via Pull Request / merge from `develop` or a release branch.
2. **Always work on `develop` or a feature/fix branch:**
   - Default integration branch: `develop`
   - Feature branches: `feat/<short-name>`
   - Bugfix branches: `fix/<short-name>`
   - Documentation branches: `docs/<short-name>`
3. **Verify the current branch before committing or pushing:**
   - If the current branch is `main`, immediately switch to `develop` or create a new branch from `develop` before making any commit.
4. **Use Conventional Commits:**
   - Prefix commit messages with `feat:`, `fix:`, `refactor:`, `docs:`, `ci:`, or `chore:`.
5. **Release tags (`vX.Y.Z`):**
   - Only create release tags when explicitly requested by the user after `develop` has been merged into `main`.
