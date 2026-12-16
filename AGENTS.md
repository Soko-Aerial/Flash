# Flash project guidance

Flash spans Android and desktop, messaging, calls, nearby discovery, file transfers, Hub services and a web admin console. Check the target module and current branch before applying platform assumptions.

## Finish the requested outcome

- Follow the user's current scope. For a review, report findings. For a prototype, deliver the prototype. For implementation, continue through integration, verification and refinement. A plan, a first render, one component or one passing test is a checkpoint.
- Make routine, reversible decisions independently. If a detail is open, choose a defensible default and explain consequential choices at handoff. Ask when a missing decision materially changes the outcome, authority, risk or cost. Continue independent work while waiting.
- Work in reviewable steps. For a narrow bug, fix its cause and test the regression. For a redesign, change related components, layout, navigation, state and tests together as needed. Fix problems you introduce. Leave unrelated work alone.
- If a tool or test is unavailable, diagnose it, try a safe alternative and finish what can be verified independently. Respect explicit owner holds, real dependencies and release requirements. Apply each hold only to the action it covers. Never invent a pass, approval or benchmark.
- Before stopping, walk through the original request. If the next useful step is within scope and feasible, take it. Report any remaining blocker and exactly what it prevents.

## Start from the current project

Inspect the working tree, relevant code, tests and latest applicable handoff in `logs/handoff.md`. Check recent changes where they explain the work. Preserve edits by the owner and other agents. Consult only the relevant parts of these references.

| Work | Reference |
| --- | --- |
| UI, interactions and visual identity | Current screens, shared theme, approved mockups and relevant `docs/ui/` specs. Use `ui-research-index.md` and `flash-premium-chat-ui-implementation.md` to locate requirements. |
| Layout, sizing, panes, density or resize | Read the applicable parts of `docs/migration/ADAPTIVE-UI-PLAN.md` before changing layout behavior. |
| Roadmap implementation | Check `docs/plans/FLASH-MASTER-ROADMAP.md` and read `docs/plans/IMPLEMENTER-EXPECTATIONS.md` before implementing a phase. For Hub integration apply `docs/plans/HUB-QUALITY-CONTRACT.md`. |
| Architecture, compatibility and trust | `docs/architecture.md`, `docs/decisions.md`, `docs/protocol.md`, `docs/security.md` and relevant tests. |
| Failures, device checks and performance | Relevant entries in `logs/errors.md`, `logs/experiments.md`, `docs/testing/TEST-BACKLOG.md`, `docs/testing/PROBES.md` and `docs/ui/performance.md`. |

Use code and tests to establish actual behavior. Use current requirements and accepted decisions to establish intended behavior. Cross-check dated notes against later decisions and the active task. Old “next” prompts, status labels, sample code and archived project snapshots describe prior sessions. Keep archived instructions out of the active workflow. If a required contract is missing, isolate the dependent work and flag the gap.

## Design a complete experience

**Start with what someone is trying to do.** Identify what they need to see first, the action they should be able to take and the feedback that tells them it worked. Choose a visual direction that serves those goals. Treat every Flash surface as worthy of the same level of care.

- **Match the brief.** For polish, preserve what works and make focused improvements. For a redesign, explore substantially different compositions when useful. Vary hierarchy, density, placement, navigation and interaction before settling on colors. Choose and implement the strongest approach unless the owner requested options or approval first. If the owner supplied an exact target, honor it.
- **Design in context.** Prototype a whole screen or flow early. Iterate on connected pieces together. The component index, UI numbers, research templates and design status labels support discovery and tracking. There is no fixed component order, research quota or per-component approval step by default. Document important choices alongside implementation.
- **Give Flash a recognizable identity.** Use type, spacing, alignment, color, icons, imagery and motion deliberately. Reuse or extend shared Flash tokens and components where they help. A custom layout, drawing or interaction is welcome when it improves the experience. Use Material, native or custom controls according to fit, usability and accessibility. Preserve the coherent Flash icon language. Avoid copying another app or applying one decorative treatment to every screen.
- **Respect decisions in their original scope.** Check ADR-355 for chat, ADR-392 and `docs/ui/hub-v4-badge.md` for Hub, and `docs/ui/transfers-nearby-refinement.md` for the compact Transfers and Nearby screens. A prior decision about one screen does not set the style of every surface. Preserve approved details unless the current brief or a newer decision changes them.
- **Make the flow real.** Wire visible actions to actual state, callbacks and navigation. Preserve drafts, selection, scroll position, focus and back behavior where appropriate. Consider empty, busy, offline, denied, partial, failed, retry and success states as applicable. Keep fictional data in previews and tests.
- **Adapt to the platform.** Consider narrow phones, tablets, resizable desktop panes and the web where supported. Account for touch, keyboard, mouse, focus, system insets, text scaling, long names, localization, contrast, screen readers, themes and reduced motion. Use motion to explain changes, give feedback or maintain continuity. Keep frequent actions responsive and avoid unnecessary animation.
- **Critique the result.** When possible, render the real implementation, inspect representative sizes and exercise the main path and a meaningful edge case. Look for competing actions, weak hierarchy, clipping, awkward spacing, unclear feedback and distracting movement. Fix what you find and inspect again. If rendering is unavailable, use available layout or state tests and record what still needs visual review.
- Use `@taste-skill`, `@impeccable` and `@animate` when available and relevant. If unavailable, assess hierarchy, typography, palette, contrast, interaction and motion directly. Never claim to have run a tool you did not use.

For example, on an interrupted transfer, make the affected file, what happened and the available recovery action easy to find. Keep counts, bytes, progress, speed, ETA, connection type and pause or retry state accessible where meaningful. Show uncertainty honestly. Keep protocol diagnostics in debug views. Decide how to present those facts based on the screen and task.

## Protect behavior and user data

- Follow existing Kotlin, Compose and multiplatform boundaries. Keep UI, discovery, transport and the shared transfer engine separate. Preserve supported behavior across affected hosts. Check current official platform guidance for changing APIs, permissions, storage, services and background restrictions.
- Keep peer approval, identity and certificate checks, encryption, trust boundaries, integrity checks, metadata validation and safe destination paths intact. Respect storage grants. Stream large files and validate persisted transfer and file identity before resuming. Never log secrets or unnecessary user data.
- Preserve wire compatibility, data migrations and public contracts. Document architectural decisions and update protocol documentation and tests when affected. Check licenses, compatibility, cost and version before adding dependencies. Record the reason and alternatives. Respect ADR-003 on proprietary chat SDKs and source.
- Preserve permissions, authentication, privacy, localization and content security policy on the admin console. Keep restricted actions and confidential data protected across all UI states.

## Build and device boundaries

- On the owner's shared development PC, serialize **every** Gradle invocation through the project lock from your worktree root. Use `tools\flash-gradle.cmd <args>` or `powershell -File tools\flash-gradle.ps1 <args>` on Windows. Exit 75 means busy. Work on something independent and retry. Never bypass the shared lock with a direct wrapper call. If the shared host changed, check the repository for its supported lock command.
- In an isolated cloud workspace, use the repository's documented build commands locally. The shared PC lock is specific to that machine. Cloud agents must not access the owner's PC or phone. Follow applicable branch, worktree and coordination rules in `docs/plans/HUB-PARALLEL-AGENTS-PROTOCOL.md` where adopted.
- Only the agent assigned by the owner to a device session may use the connected phone. Never uninstall or clear the app. Preserve local data, keys and unrelated changes.
- Respect authorization for commits, pushes, merges, signing, publishing and deployment. Keep commits focused and verify the relevant changes first. Run server changes on the test server before formal deployment (D-16). A test prerequisite does not grant deployment permission.

## Verify and hand off

1. Run the relevant builds, tests and static checks. Exercise both hosts for shared behavior where practical. Investigate failures and rerun affected checks after fixes. For performance claims, measure against a comparable baseline and record the environment.
2. Distinguish implementation, host tests, rendered UI review, physical device checks and release acceptance. Real devices are required for final networking and device-specific claims. Keep UI-045 and other applicable acceptance checks intact. For example, verify the current status of `PARITY-OVF-SIGNOFF` before M2. Pending hardware checks do not block independent feature work.
3. Record outstanding manual or device checks in `docs/testing/TEST-BACKLOG.md` in the same session before switching topics. Reuse existing IDs where possible. Include setup, steps, concrete pass criteria, source and TODO status. Retain linked plan checks. Record results with status, date, available device and revision details in the results log and source. Link failures to an error entry. Preserve past tests and mark obsolete ones with a reason.
4. After meaningful work, summarize changes, reasons, verification and remaining work in `logs/progress.md`. Refresh `logs/handoff.md` for a changed project state or stopping point. Record significant failures, causes and fixes in `logs/errors.md`, experiments in `logs/experiments.md` and durable decisions in `docs/decisions.md`. Link related entries and preserve useful history, including superseded findings. Keep dated progress out of this file.
5. Report what changed, what was verified and what remains uncertain. Mention any consequential assumption, unresolved failure or explicit hold.
