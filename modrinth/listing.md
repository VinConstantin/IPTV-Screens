# Modrinth listing

## Fields to copy

| Field | Value |
| --- | --- |
| Name | IPTV Screens |
| URL slug | `iptv-screens` |
| Summary | Build a wall of black concrete and watch live TV, movies and shows on it with your friends, using your own playlist. |
| Description | Contents of `description.md` |
| Project type | Mod |
| Categories | Decoration, Social, Technology |
| Environment | Required on both client and server |
| License | MIT |
| Source | https://github.com/VinConstantin/MinecraftIPTV |
| Issues | https://github.com/VinConstantin/MinecraftIPTV/issues |

Why not "Minecraft IPTV": Mojang's usage guidelines don't allow "Minecraft" as the primary or dominant part of a name.
Other options: "Concrete TV" (`concrete-tv`), "IPTV" (`iptv`). All three slugs were free on 2026-12-31.

## Version

| Field | Value |
| --- | --- |
| Version number | 1.1.0 |
| Title | IPTV Screens 1.1.0 |
| Channel | Release, or Beta if it has not been tested on a real server |
| Loader | Fabric |
| Game version | 26.4.1 |
| Required dependency | Fabric API |
| Optional dependency | Mod Menu |
| File | `build/libs/iptv-screens-1.1.0.jar` (not the `-sources` jar) |

Changelog:

> First release on Modrinth. Watch live channels, movies and TV shows from your own M3U playlist or Xtream Codes account on black concrete screens, together with other players.

Version 1.1.0 cannot talk to 1.0.0: the server and every player must use the same version.

## Images: make these yourself

Modrinth's content rules (section 6.2) forbid icons and gallery images created by or derived from generative AI. Use real screenshots.

Press F1 to hide the interface and F2 to take a screenshot. Show video you have the right to publish: your own footage, or an open film such as Big Buck Bunny (CC BY, so credit it in the caption). Avoid TV channels, logos and sports broadcasts, and make sure no playlist address or password is visible.

**Icon:** square PNG, 512 x 512. Build a 4 x 3 screen in a simple frame, show one bright, simple picture on it, and photograph it straight on. Crop to a square, then check that it is still readable at 64 x 64.

**Gallery:** 1920 x 1080.

| # | Shot | Title | Description |
| --- | --- | --- | --- |
| 1 (featured) | Outdoor cinema at night, 16 x 9 screen, a few players watching from behind | Outdoor cinema | Build a screen as big as you like and watch together. |
| 2 | Cosy living room, 7 x 4 screen, sofa and lamps | Living room TV | All you need is black concrete. |
| 3 | Two screens side by side in a bar | Several screens | Each screen can show its own channel. |
| 4 | Chat open with `/iptv search` results, screen behind | Channel search | Search the playlist and click a result to watch. |
| 5 | Settings screen (hold T + V). `5-settings.png` shows the old screen; `5-settings-1.1.png` is a small real screenshot of the new one | Personal settings | Every player picks their own volume, quality and range. |

## Before you submit

- [ ] Apply the "Contains AI-generated content" disclosure: this description was written with AI, and rule 6.1 requires it. The rule also covers projects where a substantial portion of the code is AI output.
- [ ] Check rule 6.2 if AI wrote most of the mod: projects that are primarily AI output may not be published publicly.
- [ ] Make the GitHub repository public. Its address returned 404 on 2026-12-31, so the source and issue links would be broken.
- [x] Use the same name in `fabric.mod.json` and the language files.
- [ ] Replace the images: 1 to 4 were made for 1.0.0 and none shows the new on-screen menu. Check that each one follows the rule above about real screenshots.
- [x] Compare `description.md` with the final code. It describes 1.1.0 as of 2026-12-31.

Rules: https://modrinth.com/legal/rules and https://www.minecraft.net/en-us/usage-guidelines
