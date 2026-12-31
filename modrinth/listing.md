# Modrinth listing

## Fields to copy

| Field | Value |
| --- | --- |
| Name | IPTV Screens |
| URL slug | `iptv-screens` |
| Summary | Build a wall of black concrete and watch live TV, movies and shows on it with your friends, using your own playlist or YouTube. |
| Description | Contents of `description.md` |
| Project type | Mod |
| Categories | Decoration, Social, Technology |
| Environment | Required on both client and server |
| License | MIT |
| Source | https://github.com/VinConstantin/IPTV-Screens |
| Issues | https://github.com/VinConstantin/IPTV-Screens/issues |

Why not "Minecraft IPTV": Mojang's usage guidelines don't allow "Minecraft" as the primary or dominant part of a name.
Other options: "Concrete TV" (`concrete-tv`), "IPTV" (`iptv`). All three slugs were free on 2026-12-31.

## Version

| Field | Value |
| --- | --- |
| Version number | 1.5.0 |
| Title | IPTV Screens 1.5.0 |
| Channel | Release, or Beta if it has not been tested on a real server |
| Loader | Fabric |
| Game version | 26.4.1 |
| Required dependency | Fabric API |
| Optional dependency | Mod Menu |
| File | `build/libs/iptv-screens-1.5.0.jar` (not the `-sources` jar) |

Changelog:

> First release on Modrinth. Watch live channels, movies and TV shows from your own M3U playlist or Xtream Codes account, and YouTube videos, on black concrete screens, together with other players.

Update the server and every player to 1.5.0 together: 1.3 and older do not know YouTube, 1.4 needs a server that YouTube does not block, and 1.0.0 cannot connect at all.

## Images

The files are in `gallery/`: 1920 x 1080 in-game screenshots of the mod, taken by an automated script in scenes the script built. They only show open films, no real channels, addresses or passwords.

| File | Title | Description |
| --- | --- | --- |
| `1-outdoor-cinema.png` (featured) | Outdoor cinema | Build a screen as big as you like and watch together. Film: Big Buck Bunny, (c) Blender Foundation, CC BY 3.0. |
| `2-living-room.png` | Living room TV | All you need is black concrete. Film: Big Buck Bunny, (c) Blender Foundation, CC BY 3.0. |
| `3-movies.png` | Browse with posters | Right-click the screen to pick a movie, a show or a channel. Artwork: Blender open films, CC BY. |
| `4-home-menu.png` | On-screen menu | Continue where you stopped. Films: Big Buck Bunny and Sintel, (c) Blender Foundation, CC BY 3.0. |
| `5-controls-and-subtitles.png` | Controls and subtitles | Pause, jump and set your own volume on the screen. Film: Sintel, (c) Blender Foundation, CC BY 3.0. |
| `6-languages.png` | Audio and subtitles | Choose the languages available in the file. Film: Sintel, (c) Blender Foundation, CC BY 3.0. |
| `7-two-screens.png` | Several screens | Each screen can show something different. Films: Sintel and Big Buck Bunny, (c) Blender Foundation, CC BY 3.0. |
| `8-settings.png` | Personal settings | Every player picks their own volume, quality and range. Film: Big Buck Bunny, (c) Blender Foundation, CC BY 3.0. |

Modrinth's content rules (section 6.2) forbid icons and gallery images created by or derived from generative AI. No image generator was used here, but AI wrote the script that built and photographed the scenes.

## Before you submit

- [ ] Apply the "Contains AI-generated content" disclosure: this description was written with AI, and rule 6.1 requires it. The rule also covers projects where a substantial portion of the code is AI output.
- [ ] Check rule 6.2 if AI wrote most of the mod: projects that are primarily AI output may not be published publicly.
- [x] The GitHub repository is public, at its new address.
- [x] Use the same name in `fabric.mod.json` and the language files.
- [ ] Decide about YouTube: its terms do not allow playback outside of its own player, and the mod downloads two programs (yt-dlp, Deno) after the player agrees. A moderator may ask about either one.
- [ ] Upload the pictures from `gallery/`. Check that the project icon follows the rule about AI images.
- [x] Compare `description.md` with the final code. It describes 1.5.0 as of 2026-12-31.

Rules: https://modrinth.com/legal/rules and https://www.minecraft.net/en-us/usage-guidelines
