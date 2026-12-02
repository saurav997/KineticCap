---
name: wayfinder
description: "Log every meaningful project change locally with structured context so the team can reconstruct decisions, model swaps, test results, and progress. Use after features, optimizations, tests, or research updates."
type: workflow
lifecycle: active
---

# Wayfinder — Local Change Logger

## When to use
Invoke after any completed deliverable, model change, optimization, test result, or research finding.

## Instructions
1. Create or append to `.wayfinder/log.md` in the project root.
2. Every invocation updates README.md in the same pass as `.wayfinder/log.md`. This is unconditional. In that same pass, append a dated line under `## Wayfinder notes` that matches the log summary, and revise any feature sentence the change made untrue. Do not skip the README because the log was written.
3. Add a new entry with the following structure:

```markdown
## YYYY-MM-DD HH:MM — <short title>

**Agent:** <Frontend | Backend | Optimization | Researcher | Tester | Orchestrator>
**Type:** <feat | fix | perf | research | test | refactor>
**Summary:** One-sentence description of what changed and why.

**Details:**
- What was done
- Key decisions or trade-offs
- Files touched (relative paths)
- Measured impact (FPS, latency, accuracy, etc.) if available

**Next:** Immediate follow-up action or blocker.
```

4. Keep entries concise and factual.
5. If a Git commit was made, include the commit hash or message in the entry.
6. Do not log secrets or large binary content.

## Example
```markdown
## 2026-12-01 14:30 — MediaPipe pose overlay

**Agent:** Frontend
**Type:** feat
**Summary:** Added real-time skeleton overlay using MediaPipe Pose on CameraX preview.

**Details:**
- Integrated MediaPipe Tasks Pose Landmarker
- Overlay aligned to preview surface
- Files: app/src/main/java/.../PoseOverlay.kt, CameraScreen.kt
- ~28 FPS on mid-range device

**Next:** Pass landmarks to joint-angle calculator.
```
