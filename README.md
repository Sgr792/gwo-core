# Guns Workshop Origins

> [!IMPORTANT]
> **Unofficial Minecraft 26.4 NeoForge port by [HerraStudio](https://github.com/HerraStudio/gwo-core).** This community project has no official affiliation with or endorsement from the upstream authors.
>
> Original project by [Sgr792](https://github.com/Sgr792/gwo-core) and the [GWO contributors](https://github.com/Sgr792/gwo-core/graphs/contributors). Thank you for making the source available. HerraStudio adapted the build, game APIs and rendering from 2026-12-14 to 2026-12-18.
>
> The source remains [GPL-3.0-only](LICENSE). [Separate asset terms](ASSET-NOTICE.md) apply to models, textures, animations, audio and other media.

**Preview 2 · archived 2026-12-18 · source only.** The port targets Minecraft 26.4, NeoForge 26.4.0.31-beta and Java 25. No stable release has been published. The test rifle worked with built-in Vulkan, including magnified sights and a tested Iris shader pack. OpenGL still reports errors. Protected packs and full material parity remain unresolved. See [verification and limitations](PORTING.md#preview-verification).

Guns Workshop Origins (GWO) is a Minecraft firearms mod powered by external content packs. The core handles registration, attachment customization, ammunition, reloads, animation playback, first- and third-person rendering, and multiplayer synchronization. Packs use JSON, Lua and glTF. See the [original GWO Wiki](https://wiki.playgwo.com/).

## Build from source

Use JDK 25 and the included Gradle wrapper. The first build needs network access for dependencies. No content pack or shader pack is required to build.

```powershell
git clone --branch port/26.4-neoforge-vulkan --single-branch https://github.com/HerraStudio/gwo-core.git
cd gwo-core
.\gradlew.bat clean test build
```

Use `./gradlew` on Unix-like systems. Install **`build/libs/gwo-1.1.2-mc26.4.jar`**. It includes the required jMonkeyEngine and LuaJ libraries. The `-thin.jar` omits them. Use `shadowJar` to build just the installable artifact. For graphics checks and the expected SHA-256, see [PORTING.md](PORTING.md#preview-verification).

## Run with a content pack

1. Copy the installable JAR to an isolated NeoForge instance's `mods/` directory. For a development launch, use `runClient` or `runServer` instead of copying the JAR.
2. Start the instance once and close it. Look for `gwo/` in the game directory. The log entry `gwo content-pack folder` gives its location.
3. Put a compatible unprotected pack in `gwo/` as a directory or ZIP with `pack.mcmeta` at its root. Use matching packs on clients and servers.
4. Restart, enter a Creative world and check the GWO inventory tab. The core repository does not supply a playable gun pack.

## Source guide

| Area | Entry points |
| --- | --- |
| Registration and packs | [GwoMod](src/main/java/com/sgr792/gwo/GwoMod.java) · [ExternalContentPacks](src/main/java/com/sgr792/gwo/content/ExternalContentPacks.java) |
| Integration and multiplayer | [GwoApi](src/main/java/com/sgr792/gwo/api/GwoApi.java) · [Events](src/main/java/com/sgr792/gwo/api/event) · [ModPayloads](src/main/java/com/sgr792/gwo/network/ModPayloads.java) |
| Animation | [GunAnimationHandler](src/main/java/com/sgr792/gwo/client/animation/GunAnimationHandler.java) · [RuntimePoseGraph](src/main/java/com/sgr792/gwo/client/runtime/RuntimePoseGraph.java) |
| Rendering | [GltfGunRenderer](src/main/java/com/sgr792/gwo/client/GltfGunRenderer.java) · [FirstPersonRenderCoordinator](src/main/java/com/sgr792/gwo/client/render/context/FirstPersonRenderCoordinator.java) · [Direct renderer](src/main/java/com/sgr792/gwo/client/render/gpu/GwoFirstPersonDirectRenderer.java) · [Optics](src/main/java/com/sgr792/gwo/client/render/scope) · [Shaders](src/main/resources/assets/gwo/shaders/core) |
| Verification | [Port tests](src/portTest/java/com/sgr792/gwo) · [Build configuration](build.gradle) · [Version pins](gradle.properties) |

Original copyright notices and license text remain unchanged. The source license grants no additional rights to extract or redistribute protected media. See [ASSET-NOTICE.md](ASSET-NOTICE.md).
