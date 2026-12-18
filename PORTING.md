# GWO 26.4 port history and verification

HerraStudio archived this unofficial source preview on 2026-12-18. [README](README.md) covers installation, attribution and source navigation. [LICENSE](LICENSE) and [ASSET-NOTICE.md](ASSET-NOTICE.md) retain the upstream terms.

## History

| Milestone | Changes |
| --- | --- |
| [Upstream 1.1.2](https://github.com/Sgr792/gwo-core/commit/fd241e1da2753e62f22c4e3033844667d7493fda) | The reference build passed on Minecraft 1.21.1, NeoForge 21.1.233 and Java 21. HerraStudio started the port on 2026-12-14. |
| [Preview 1](https://github.com/HerraStudio/gwo-core/commit/1e636fd70d08bd445867bedfc6332c9fb649cf86) · 2026-12-17 | Migrated the toolchain, game APIs and RenderPearl paths. The M4A1 fixture exercised iron sights, fire and reload. Third-person occlusion and optical sights remained open. The filename and mod metadata include `mc26.4`. |
| [Preview 2](https://github.com/HerraStudio/gwo-core/commit/0ded9b80999cce52eab1c381110e8099cac6354c) · 2026-12-18 | Restored the test rifle’s grip, magnified sights, thermal occlusion and Iris hand and world rendering. Verified detachable optics and per-shot synchronization. The archive changes documentation only. |

## Technical decisions

- **Build and identity.** The [26.4 MDK](https://github.com/NeoForgeMDKs/MDK-26.4-ModDevGradle/tree/0efa79c793599059dbbfc1cd4a77501337296a1e) informed the move to Java 25, Gradle 9.2.1, ModDevGradle 2.0.150 and [NeoForge 26.4.0.31-beta](https://maven.neoforged.net/releases/net/neoforged/neoforge/26.4.0.31-beta/). The build uses named game APIs without the previous Parchment overlay. Shadow uses ASM 9.10.1 and retains the LuaJ 3.0.1 and jMonkeyEngine 3.9.0-stable relocations. The identity remains `gwo`, Guns Workshop Origins, `com.sgr792.gwo`.
- **Game APIs.** Registries, commands, events, payloads, components, resource reload and block entities use the 26.4 APIs. The workbench uses ValueInput and ValueOutput. GWO retains firearm, magazine, firing, reload and synchronization ownership. External JSON, Lua and glTF remain pack inputs.
- **Animation and models.** For the tested legacy continuous ADS graph, the parser supplies a missing transition and holds the raised endpoint. Explicit bindings and disabled layers take precedence. The grip fallback applies only to an enabled Blender firearm rig with camera transforms, the expected anchor and no authored arm or gun offsets. Both adaptations leave pack files intact.
- **GPU paths.** Item definitions and `GwoItemModel` replace the old item-render hook. `GwoGeometryBatch` records vertices for later submission. GWO binds its own bone palette, skinning inputs and materials. Devices lacking separate multi-draw submit each visible range in order. Optical masks use separate coverage channels. Heat flags are registered after NeoForge clears entity state. The thermal and HUD targets start transparent.
- **Iris.** Global shader injections caused missing palette bindings on unrelated entities. Private meshes opt out of Iris vertex extension during builder creation and restore the previous flag. The renderer submits hands once after world composition using Minecraft hand depth. World draws reuse the current pose with Iris-compatible entity materials and CPU skinning for weighted meshes. This costs CPU time and limits world PBR fidelity.

## Preview verification

**Installable artifact** `build/libs/gwo-1.1.2-mc26.4.jar`

**SHA-256** `044d7ddf5bc6aea1d83526eaa9c9b3d0708e47472402614d1c8a822e2a629a7f`

Run from a fresh checkout with JDK 25 and a graphical session. The build can use the standard Gradle dependency cache. No local test instance, external pack or machine-specific script is a build input.

```powershell
.\gradlew.bat --console=plain --no-build-cache --max-workers=3 --no-parallel clean test build shaderChecks vulkanChecks openGLChecks
Get-FileHash -Algorithm SHA256 .\build\libs\gwo-1.1.2-mc26.4.jar
```

**Reproducible checks.** Windows 11 x64, JDK 25.0.3, GeForce RTX 5060 and NVIDIA 621.24. The upstream `test` task reports `NO-SOURCE`. The port runs its automated checks through dedicated Gradle tasks.

| Check | Preview 2 result |
| --- | --- |
| `portChecks` | 100 assertions passed, including Lua callbacks, grip overrides, ADS reversals, handoff and 3× zoom at 40°, 70° and 100° base FOV. |
| `shaderChecks` | 46 shader stage compilations passed. |
| `vulkanChecks` and `openGLChecks` | Built-in Vulkan 1.4.357 and OpenGL 4.6 each passed 93 pipelines, four rigid and weighted readbacks with gaps and alpha, 64-pixel lens coverage and five thermal cases. |

**In-game observations.** These came from the Preview 2 shaded JAR. Isolated NeoForge clients used an offline test identity, a separate input and observation mod and a private M4A1 fixture with Lua, training ammunition and a test optic. Those materials and session outputs are excluded from the archive. The Gradle checks do not replay these sessions.

| Scenario | Observed result |
| --- | --- |
| Packs and integration | Folder and ZIP packs loaded. An external API v1 consumer checked unique weapon identities, ammunition, state, ballistics and attachment creation by module and shared ID. |
| ADS and refit | The Vulkan world FOV changed from 70° to 26.275562° with a 58° hand FOV. The projection scaled 3.0000×. In survival on both Iris backends, a non-default optic changed module count 1 → 2 → 1 → 2. Removal returned one loose optic. Reinstallation consumed it and restored zoom. Reload kept it installed. |
| Lua and thermal | Four fire plans and one reload gave magazine counts 8 → 4 → 30 and reserve 64 → 38. Three-shot holds left 39 in reserve. A stone wall reduced central heat samples from 6,558 to 0 on Vulkan with Complementary and 5,834 to 0 on stock OpenGL. |
| Dedicated server | First boot and restart without the test mod each reloaded two ZIP definitions, saved and stopped. Class logs showed no GWO rendering, Minecraft renderer or RenderPearl backend classes. |
| Multiplayer | A loopback server recorded four aimed shots and one reload. The OpenGL observer received IDs 1–4 and matching effects once each from the Vulkan shooter. Both clients finished with 30 rounds. All three processes exited normally. |

## Known issues and next checks

The optional shader test used [Iris 1.12.5](https://modrinth.com/mod/iris/version/dTgx1HLS), [Sodium 0.9.4](https://modrinth.com/mod/sodium/version/dlZOrj9H) and [Complementary Reimagined r5.10.1](https://modrinth.com/shader/complementary-reimagined/version/fokAwHpM). The game stayed on 26.4 despite the Iris file’s `+mc26.4.1` suffix.

1. **OpenGL remains unresolved.** Iris showed the gun and optic, but texture deletion generated high-severity errors at `GlWorldCommands.java:187` with and without GWO. Stock OpenGL also reported `GL_INVALID_OPERATION` at reload or shutdown, with a trace to `Uniform$Utb.close`. Recheck both controls after renderer or driver changes.
2. Vulkan with Complementary showed arms, rifle, reticle and third-person geometry through reload and exit. Check other drivers and shader packs, world PBR, shadows, emission, flashlights and lasers. Sodium reported a NeoForge terrain shader override and a vertex writer fallback.
3. The public upstream media runtime could not open the protected test pack. The test setup lacked some sounds and the armor plate texture. Use authorized, unprotected packs to check more rigs, workbench interactions and larger multiplayer sessions. A stable NeoForge loader remains unqualified.
