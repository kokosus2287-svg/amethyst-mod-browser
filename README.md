# Amethyst Mod Browser

Android companion application for discovering Minecraft Java mods from Modrinth and CurseForge, managing a local versioned mod library, and handing installations to Amethyst / Amethyst Offline.

## Architecture decisions

- Jetpack Compose + Material 3 for the Android UI.
- Separate Modrinth and CurseForge data providers behind shared domain contracts.
- Domain models are provider-neutral; API DTOs remain inside their adapters.
- A local database tracks projects, downloaded file versions, hashes, profiles, and installation records.
- Store each downloaded artifact once in an app-managed library, identified by content hash.
- Install by physically copying the selected artifact into each target profile's mods directory. Do not rely on symlinks or hard links.
- Compatibility checks consider Minecraft version, mod loader, release metadata, and declared dependencies; report uncertainty instead of promising perfect compatibility.
- Amethyst and Amethyst Offline integrations are separate adapters. Do not guess launcher-private paths; verify supported handoff mechanisms with each launcher first.
- Offline mode filters to locally available artifacts and must not trigger remote catalog or download requests.

The initial code foundation will be a single Android app module with clear presentation/domain/data/integration package boundaries. Networking, persistence, download management, compatibility evaluation, and launcher adapters will be implemented in later steps.
