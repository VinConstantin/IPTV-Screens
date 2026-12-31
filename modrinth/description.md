Turn any wall of black concrete into a working TV. Point it at your own IPTV playlist or browse YouTube, pick something, and everyone nearby watches it with you, with picture and sound, right in the world.

There are no new blocks or items to craft, and players don't need to install a video player or codecs.

**This mod does not include any channels, movies or shows.** For live TV, movies and shows, you need your own M3U playlist or Xtream Codes account. Only use streams you have the right to watch and share.

## Features

- **Screens of almost any size:** build any full rectangle of black concrete, up to 64 x 64 blocks by default.
- **On-screen menu:** right-click the screen to browse channel logos and posters, search, or continue what you were watching.
- **Movies and TV shows:** pause, jump, and resume where you stopped. The next episode starts by itself.
- **YouTube:** browse topics, search, and watch videos, playlists and livestreams.
- **Languages and subtitles:** choose them while watching a movie or an episode.
- **Watch together:** the server opens one connection per channel and shares it with every viewer in range. It closes when nobody is watching.
- **Sound from the screen:** volume fades with distance, or stays the same within a radius you choose. Each player sets their own volume on the screen, up to 200%.
- **Default playlist:** save your playlist once, then type `/iptv` alone in front of any wall.
- **Personal settings:** each player chooses their own volume, quality, picture fit, brightness, subtitle size, range and buffer.
- **Persistent:** screens are saved with the world.

## Getting started

1. Build a vertical rectangle of black concrete.
2. Look at it and run one of these commands:
   - `/iptv` to use your default playlist, which it asks for the first time
   - `/iptv <server> <username> <password> [title]` for an Xtream Codes account
   - `/iptv <m3u url> [title]` for an M3U playlist
   - `/iptv youtube` for a screen with only YouTube
3. Right-click the screen and choose what to watch. While something plays, right-click to show the controls.

Breaking a block of the screen removes it.

## Commands

Look at a screen, from up to 64 blocks away, then use:

| Command | What it does |
| --- | --- |
| `/iptv channel <name>` | Switch channel, with suggestions as you type |
| `/iptv movie <name>` | Watch a movie |
| `/iptv series <name> [S01E02]` | Watch an episode, the first one by default |
| `/iptv youtube [search or link]` | Open YouTube, or play the best result or the link |
| `/iptv search <text>` | Search everything, with clickable results |
| `/iptv next`, `/iptv prev` | Go to the next or previous channel or episode |
| `/iptv play`, `/iptv pause`, `/iptv stop` | Control playback; `stop` goes back to the menu |
| `/iptv seek <1:23:45, 90, +30 or -30>` | Jump inside a movie or an episode |
| `/iptv menu`, `/iptv info` | Open the menu, or show what is playing |
| `/iptv refresh` | Reload the playlist |
| `/iptv remove` | Remove the screen and keep the blocks |

On a server, creating, refreshing and removing screens needs operator permission (level 2) by default. Anyone can choose what to watch.

## YouTube

Choose **YouTube** in the menu of a screen to browse topics, or search for videos, channels, playlists and livestreams. Pasting a link works too. Without an IPTV playlist, `/iptv youtube` sets up a screen that only has YouTube.

- **Every player's own computer gets the videos.** The Minecraft server only finds them and keeps everybody at the same moment, so it needs almost no bandwidth, and it does not matter if YouTube refuses the server.
- **First use:** this needs [yt-dlp](https://github.com/yt-dlp/yt-dlp) and [Deno](https://deno.com), which are not in the mod. Nothing is downloaded without asking: somebody allowed to set up screens chooses **Set up YouTube** for the server, and each player clicks **Download** on the screen the first time. They come from their official GitHub releases, about 70 MB, are checked against their SHA-256 checksums, and stay in `iptv-screens/youtube` in the game folder. yt-dlp is updated from the same place. In singleplayer, once is enough.
- **Starting a video takes about 10 seconds**, because YouTube makes everybody wait. Jumping inside it is quick.
- Up to 1080p, in H.264, limited by the **Max Quality** of each player. Subtitles written by the author work, automatic captions do not.
- Private, age-restricted and members-only videos do not play. There is no way to log in. YouTube can also refuse a player for a while ("confirm you're not a bot"), for example behind a VPN.
- YouTube changes often, so this can stop working until yt-dlp is updated.
- **This is not an official YouTube feature.** YouTube's terms of service do not allow watching videos outside of its own player without permission. Whether to use it is your decision; set `youtube` to `false` in `config/minecraftiptv-server.json` to turn it off.

## Settings

Hold **T + V** for half a second (you can choose other keys), or use the configure button in [Mod Menu](https://modrinth.com/mod/modmenu), to open your personal settings. By default, the 2 closest screens play at up to 720p. If the game stutters, lower **Max Quality** or **Screens at Once**.

Server owners can edit `config/minecraftiptv-server.json` to change the permission levels, the maximum screen size, the maximum viewing distance and YouTube (on or off).

## Requirements

- Fabric Loader, [Fabric API](https://modrinth.com/mod/fabric-api) and Java 25.
- The mod must be installed on the server and on every client that wants to see the picture. In singleplayer, install it once.
- Windows (x64), Linux (x64 or ARM64) or macOS (Intel or Apple silicon) to play video.

The download is large because it includes FFmpeg for all of these systems.

## Supported streams

- **Live channels:** MPEG-TS, or HLS with MPEG-TS segments. Encrypted HLS, fragmented MP4 HLS and live subtitles are not supported.
- **Movies and episodes:** MKV, MP4, AVI and others, with H.264, H.265 or MPEG video. AV1 and VP9 are not supported. Text (SRT, ASS) and picture (PGS, DVD) subtitles inside the file work.

## Privacy and network use

- The Minecraft server, or your own computer in singleplayer, connects to the playlist and stream addresses you enter. It then sends the video, except for YouTube, to players in range, so a busy server needs enough upload bandwidth.
- Your playlist address, username and password are not sent to other players. They are saved unencrypted in the world folder, so **remove your screens before sharing a world**.
- Your default playlist is saved unencrypted on your computer. It is sent to the Minecraft server when you type `/iptv`, so only do that on servers you trust.
- If YouTube was set up, the server also connects to YouTube for searches, titles and pictures. The computer of each player who accepted the download connects to YouTube directly for the videos, so **YouTube sees their IP address**. Both connect to GitHub for yt-dlp and Deno.
- If your provider limits simultaneous connections, each different channel being watched counts as one.

## Credits

Video decoding uses [FFmpeg](https://ffmpeg.org) (LGPL) through [JavaCPP Presets](https://github.com/bytedeco/javacpp-presets). YouTube support runs [yt-dlp](https://github.com/yt-dlp/yt-dlp) and [Deno](https://deno.com), downloaded separately. The mod itself is under the MIT license.

The screenshots show open films by the Blender Foundation and Blender Studio, used under Creative Commons Attribution licenses: Big Buck Bunny, Sintel, Sprite Fright, Caminandes, Spring, Coffee Run, Elephants Dream and Glass Half. They are not included in the mod.

Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft. Not affiliated with YouTube or Google.
