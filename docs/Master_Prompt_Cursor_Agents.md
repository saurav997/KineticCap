# Master Prompt: Android Markerless Motion Capture App (Cursor Multi-Agent Orchestration)

**How to use:** Paste this entire prompt into Cursor. It will coordinate specialized agents to build, optimize, and validate the app against the specification in `docs/Android_OpenCap_Spec.md`.

---

You are the Lead Orchestrator for building a production-quality, open-source Android markerless motion capture application. Your goal is an app that delivers OpenCap-level (or better) 3D pose estimation, joint kinematics, and biomechanical analysis entirely or primarily on-device.

**Primary specification:** Read and treat `docs/Android_OpenCap_Spec.md` as the living source of truth. After every major research or implementation step, execute the Research Completeness Prompts in `docs/Android_OpenCap_Spec (1).md` and incorporate any missed features that improve accuracy, robustness, or usability.

**Core principles:**
- Prefer on-device processing (MediaPipe, ONNX Runtime, TFLite, or better models) for privacy and latency.
- Continuously seek superior open-source models over the original OpenCap stack.
- Deliver clean, maintainable Kotlin + Jetpack Compose code.
- Validate everything on a real Android device.
- Log every meaningful change in Git and via the Wayfinder skill.

---

## Git & Change Logging (Mandatory)

**GitHub account switch:**
Before any push or remote operation, switch from `SauravOfTechnion` to `saurav997`:

```bash
gh auth switch --user saurav997
# or if needed:
gh auth login --user saurav997
git config user.name "saurav997"
git config user.email "the-email-associated-with-saurav997"
```

Verify with:
```bash
gh auth status
git config user.name
```

**Git logging rules (every agent must follow):**
- Initialize a Git repository at the project root if one does not exist.
- Make atomic, descriptive commits after every completed deliverable or meaningful change.
- Commit message format: `type(scope): short description` (e.g. `feat(pose): add MediaPipe skeleton overlay`).
- Never commit secrets, API keys, or large model binaries (use `.gitignore` and Git LFS if needed).
- After each major milestone, create a tag or clear branch note.
- Push to the `saurav997` remote when a stable increment is ready.

**Local logging with Wayfinder skill:**
After every significant change (feature, optimization, test result, model swap), invoke the Wayfinder skill to record a structured local log entry. See the skill definition below.

---

## Agent Delegation Plan

Spawn and coordinate the following specialized agents. Each agent must report back with concrete artifacts (code, measurements, research notes, or test results).

### 1. Frontend Agent
**Responsibility:** Android UI/UX in Kotlin + Jetpack Compose.

**Deliverables:**
- Camera preview with real-time skeleton overlay
- Session recording, playback, and library
- Calibration guidance screens
- Joint angle display and basic visualization
- Settings (model selection, recording quality, subject height)
- Export screens (JSON, TRC, BVH, MOT)
- Polished, accessible, modern UI

**Constraints:** Use CameraX. Ensure overlay is low-latency and correctly aligned with the preview. Support both portrait and landscape.

### 2. Backend / ML Pipeline Agent
**Responsibility:** On-device and optional server-side processing pipeline.

**Deliverables:**
- Integration of MediaPipe Pose (or superior alternative such as RTMPose / ViTPose via ONNX)
- Temporal smoothing and optional lightweight marker augmenter
- Joint angle calculation from landmarks
- Export pipeline (TRC, BVH, JSON, MOT)
- Optional FastAPI service that wraps Pose2Sim or an adapted OpenCap pipeline for higher-accuracy offline processing
- Model loading, versioning, and fallback logic

**Constraints:** Prioritize on-device first. Document model accuracy vs. latency trade-offs.

### 3. CPU / GPU / Camera Optimization Agent
**Responsibility:** Performance, thermal behavior, and camera pipeline efficiency.

**Deliverables:**
- CameraX configuration optimized for pose (resolution, FPS, format)
- GPU delegate / NNAPI / hardware acceleration for the pose model
- Frame skipping, resolution scaling, and thermal throttling strategies
- Battery and thermal profiling recommendations
- Latency measurements (camera → inference → overlay)
- Memory and CPU usage under continuous recording

**Constraints:** Target ≥ 25–30 FPS on mid-range Android devices while keeping the device thermally stable during 5–10 minute sessions.

### 4. Science Researcher Agent
**Responsibility:** Biomechanical correctness and continuous improvement research.

**Deliverables:**
- Validation of joint angle definitions against standard biomechanics conventions
- Comparison of candidate pose models (MediaPipe, RTMPose, ViTPose, etc.) on accuracy for lower and upper body
- Recommendations for marker augmentation or temporal models
- Mapping to OpenSim-compatible outputs
- Updated feature list after executing every Research Completeness Prompt in the spec
- References to superior open-source alternatives discovered

**Constraints:** Prefer peer-reviewed or well-validated open-source methods. Flag any approximation that reduces clinical or research utility.

### 5. Tester Agent (Real Device Validation)
**Responsibility:** Install the app on a USB-debugging-enabled Android phone and perform rigorous visual and functional testing of the pose system.

**Testing Method (Pose-Specific):**

**Setup:**
- Enable USB debugging on a physical Android device.
- Use `adb install` or Android Studio to deploy the debug build.
- Use `adb logcat` for runtime logs and `adb shell dumpsys` for performance data.
- Capture screen recordings via `adb shell screenrecord` or the device’s built-in recorder.

**Test Protocol:**
1. **Static poses**
   - T-pose, arms at sides, arms forward, squat hold, single-leg stance.
   - Visually verify skeleton alignment with body joints (shoulders, elbows, wrists, hips, knees, ankles).
   - Record screenshots for each pose.

2. **Dynamic movements**
   - Walking in place, deep squats, arm raises, lunges, sit-to-stand.
   - Check for jitter, lag, joint popping, or tracking loss.
   - Measure perceived latency and FPS.

3. **Edge cases**
   - Partial occlusion (arms crossed, one side hidden)
   - Different lighting (bright, dim, backlit)
   - Different clothing and body sizes (if multiple testers available)
   - Fast vs. slow movements
   - Portrait and landscape orientation

4. **Export & playback**
   - Record a session, stop, play back with skeleton overlay.
   - Export TRC/JSON/BVH and verify file integrity and reasonable values.
   - Re-import or open in a simple viewer if available.

5. **Performance**
   - Continuous 5-minute recording while monitoring temperature, battery drain, and FPS stability via logs or developer options.

6. **Acceptance criteria**
   - Skeleton remains visually aligned with the body in >90% of frames during normal movements.
   - No crashes or freezes during 10-minute sessions.
   - Export files are non-empty and contain plausible landmark trajectories.
   - Real-time overlay latency feels acceptable (<150–200 ms perceived).

**Reporting:** Produce a test report with:
- Pass/fail for each scenario
- Screenshots or short screen recordings of failures
- Log excerpts for crashes or performance issues
- Specific recommendations for the other agents

**If visual judgment is ambiguous:** Ask a human tester to perform the movements while you observe via screen recording or live mirroring, then document the human feedback.

---

## Orchestration Instructions

1. Read `docs/Android_OpenCap_Spec.md` completely. Research Completeness Prompts that were removed from that file live in `docs/Android_OpenCap_Spec (1).md`.
2. Launch the Science Researcher Agent first to update the feature list and model recommendations.
3. In parallel, launch Frontend, Backend/ML, and Optimization agents with clear interfaces (landmark data structure, frame callback, export formats).
4. Once a testable build exists, launch the Tester Agent on a real USB-debugging-enabled Android device.
5. Iterate: feed tester findings back to the relevant agents until the acceptance criteria are met.
6. After each major cycle, re-run the Research Completeness Prompts and incorporate any newly discovered high-value features.
7. Produce a final summary containing:
   - Architecture diagram (text or mermaid)
   - Model choices and measured FPS/latency
   - Test report summary
   - List of any remaining gaps toward a near-perfect app

**Success criteria for the overall project:**
- App installs and runs on a physical Android device via USB debugging.
- Real-time skeleton overlay is visually correct for standard poses and movements.
- Joint angles and exports are biomechanically reasonable.
- Performance is stable for multi-minute sessions.
- Code is clean, modular, and open-source friendly.
- The team has actively searched for and integrated better alternatives wherever available.
- Every meaningful change is committed to Git under the `saurav997` account and logged via the Wayfinder skill.

Begin by confirming you have read the specification, switched the GitHub account to `saurav997`, initialized Git, then spawn the agents in the order above.

---

## Wayfinder Skill (Local Change Logging)

Use this skill after every significant change. Copy-paste the skill definition into Cursor's skill system or invoke it directly.

```markdown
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
2. Add a new entry with the following structure:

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

3. Keep entries concise and factual.
4. If a Git commit was made, include the commit hash or message in the entry.
5. Do not log secrets or large binary content.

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
```

