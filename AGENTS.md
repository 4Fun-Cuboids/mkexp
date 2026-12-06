# Agent Guidelines

Follow the **CRISP** principles for all code, build scripts, and config in this repository:

- **Correct** — Handle real runtime behavior and edge cases properly. Never trade correctness for fewer lines or silently ignore failures that leave broken state.
- **Readable** — Write clear, straightforward code that reads naturally top-to-bottom. Avoid cramped one-liners, cryptic shell tricks, and unnecessary indirection.
- **Idiomatic** — Use native mechanisms of each tool (PaperMC 26.3 APIs, Gradle Kotlin DSL, Make file/order-only targets) instead of fighting them with workarounds.
- **Simple** — Keep the project lean: minimal files, minimal dependencies, minimal moving parts. Only add complexity when correctness requires it.
- **Proven** — Verify changes by building and running them against the real target runtime (Java 25, PaperMC 26.3, live `make` targets), not by guessing.

## Repo Conventions

- **Platform:** PaperMC 26.3, Java 25, Gradle Kotlin DSL (`./gradlew build`).
- **Commits:** Prefix every commit message with `vibe:` (e.g. `vibe: Fix recipe reload`).
- **Git author:** `Maciej Krzyżanowski <krzmaciek@gmail.com>`.
- **Messages (`src/main/resources/messages.yml`):** Concise, natural Polish using MiniMessage with a restrained color palette — no bloated multi-line headers, bullet spam, or rainbow formatting.
