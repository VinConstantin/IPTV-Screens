Turn any wall of black concrete into a working TV. Point it at your own IPTV playlist, pick a channel, a movie or a TV show, and everyone nearby watches it with you, with picture and sound, right in the world.

There are no new blocks or items to craft, and players don't need to install a video player or codecs.

**This mod does not include any channels, movies or shows.** You need your own M3U playlist or Xtream Codes account. Only use streams you have the right to watch and share.

## Features

- **Screens of almost any size:** build any full rectangle of black concrete, up to 64 x 64 blocks by default.
- **On-screen menu:** right-click the screen to browse channel logos and posters, search, or continue what you were watching.
- **Movies and TV shows:** pause, jump, and resume where you stopped. The next episode starts by itself.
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
3. Right-click the screen and choose what to watch. While something plays, right-click to show the controls.

Breaking a block of the screen removes it.

## Commands

Look at a screen, from up to 64 blocks away, then use:

| Command | What it does |
| --- | --- |
| `/iptv channel <name>` | Switch channel, with suggestions as you type |
| `/iptv movie <name>` | Watch a movie |
| `/iptv series <name> [S01E02]` | Watch an episode, the first one by default |
| `/iptv search <text>` | Search everything, with clickable results |
| `/iptv next`, `/iptv prev` | Go to the next or previous channel or episode |
| `/iptv play`, `/iptv pause`, `/iptv stop` | Control playback; `stop` goes back to the menu |
| `/iptv seek <1:23:45, 90, +30 or -30>` | Jump inside a movie or an episode |
| `/iptv menu`, `/iptv info` | Open the menu, or show what is playing |
| `/iptv refresh` | Reload the playlist |
| `/iptv remove` | Remove the screen and keep the blocks |

On a server, creating, refreshing and removing screens needs operator permission (level 2) by default. Anyone can choose what to watch.

## Settings

Hold **T + V** for half a second (you can choose other keys), or use the configure button in [Mod Menu](https://modrinth.com/mod/modmenu), to open your personal settings. By default, the 2 closest screens play at up to 720p. If the game stutters, lower **Max Quality** or **Screens at Once**.

Server owners can edit `config/minecraftiptv-server.json` to change the permission levels, the maximum screen size and the maximum viewing distance.

## Requirements

- Fabric Loader, [Fabric API](https://modrinth.com/mod/fabric-api) and Java 25.
- The mod must be installed on the server and on every client that wants to see the picture. In singleplayer, install it once.
- Windows (x64), Linux (x64 or ARM64) or macOS (Intel or Apple silicon) to play video.

The download is large because it includes FFmpeg for all of these systems.

## Supported streams

- **Live channels:** MPEG-TS, or HLS with MPEG-TS segments. Encrypted HLS, fragmented MP4 HLS and live subtitles are not supported.
- **Movies and episodes:** MKV, MP4, AVI and others, with H.264, H.265 or MPEG video. AV1 and VP9 are not supported. Text (SRT, ASS) and picture (PGS, DVD) subtitles inside the file work.

## Privacy and network use

- The Minecraft server, or your own computer in singleplayer, connects to the playlist and stream addresses you enter. It then sends the video to players in range, so a busy server needs enough upload bandwidth.
- Your playlist address, username and password are not sent to other players. They are saved unencrypted in the world folder, so **remove your screens before sharing a world**.
- Your default playlist is saved unencrypted on your computer. It is sent to the Minecraft server when you type `/iptv`, so only do that on servers you trust.
- If your provider limits simultaneous connections, each different channel being watched counts as one.

## Credits

Video decoding uses [FFmpeg](https://ffmpeg.org) (LGPL) through [JavaCPP Presets](https://github.com/bytedeco/javacpp-presets). The mod itself is under the MIT license.

Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.
