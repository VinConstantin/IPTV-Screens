# IPTV Screens

A Fabric mod to watch the live TV, movies and TV shows of your own IPTV playlist, and YouTube, on black concrete screens, together with the other players.

- **Any size**: build a wall of black concrete, from 1x1 to 64x64 blocks.
- **On-screen menu**: right-click the screen, from up to 64 blocks away, to browse posters and channel logos, search, or continue what you were watching. Everybody in front of the screen sees the same menu.
- **Movies and episodes**: pause, jump, resume where you stopped, next episode starts by itself.
- **Languages and subtitles**: choose them while watching a movie or an episode. The next episodes keep your choice.
- **YouTube**: browse, search and watch videos, playlists and livestreams.
- **Multiplayer**: the Minecraft server opens *one* connection to the IPTV provider and shares it with the players near the screen, so an account limited to one connection is enough for everybody.
- **Directional sound** that fades with distance, or keeps the same volume in a fixed radius.
- **No video player to install**: FFmpeg is included for Windows, Linux (x64, ARM64) and macOS.

## Requirements

| | |
|---|---|
| Minecraft | 26.4.1 |
| Fabric Loader | 0.20.1 or later |
| Fabric API | 0.170.1 or later |
| Java | 25 |
| Mod Menu | optional |

Put the same jar in the `mods` folder of **the server and every player**. In singleplayer, the client is enough.

## Usage

1. Build a full rectangle of black concrete, standing up like a wall.
2. Look at it and run one of these:

   ```
   /iptv <server> <username> <password> [title]
   /iptv <m3u url> [title]
   ```

   For example: `/iptv http://example.com:8080 myname mypassword`
   Or just `/iptv` to use your **default playlist**. The first time, it asks for it; you can change it in the settings.
3. Right-click the screen and choose something. The optional title starts something directly: a channel name, `movie:Some Movie` or `series:Some Show S01E02`.

While something is playing, right-click to show the controls, including the audio language and the subtitles. The volume slider, up to 200%, only changes your own volume. The mouse wheel scrolls the menu, and changes the volume while the controls are visible. Hold sneak to use the item in your hand instead, for example to place a block on the screen. Breaking a block of the screen removes it.

### Commands

All of them act on the screen you are looking at.

| Command | |
|---|---|
| `/iptv` | Set up the screen with your default playlist, or open its menu |
| `/iptv channel <name>` | Watch a channel |
| `/iptv movie <name>` | Watch a movie |
| `/iptv series <name> [S01E02]` | Watch an episode, the first one by default |
| `/iptv youtube [search or link]` | Open YouTube, or play the best result or the link |
| `/iptv search <text>` | Search everything, with clickable results |
| `/iptv play`, `pause`, `stop` | `stop` goes back to the menu |
| `/iptv seek <1:23:45, 90, +30 or -30>` | Jump inside a movie or an episode |
| `/iptv next`, `prev` | Next or previous channel or episode |
| `/iptv menu`, `info` | |
| `/iptv refresh` | Download the playlist again |
| `/iptv remove` | Remove the screen, not the blocks |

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

**Each player** has their own settings, in Mod Menu or by holding `T` + `V` for half a second (you can choose other keys): default playlist, volume, hearing distance, fade with distance, directional sound, mute in background, quality, picture fit, brightness, subtitle size, video distance, number of screens at once and buffer.

**The server** reads `config/minecraftiptv-server.json` when it starts:

| Setting | Default | |
|---|---|---|
| `setupPermissionLevel` | 2 | Permission level to create and remove screens |
| `channelPermissionLevel` | 0 | Permission level to use screens; 0 is everybody |
| `maxScreenSize` | 64 | Largest side of a screen, in blocks |
| `maxViewDistance` | 128 | No video is sent to players further than this |
| `youtube` | true | Whether screens can play YouTube |

Permission mods can use the nodes `minecraftiptv:setup` and `minecraftiptv:use` instead of these levels. The owner of a singleplayer world can always do everything.

## Good to know

- The account is saved **unencrypted** in the world folder, in the saved data of each dimension. It is never sent to the players, but do not share a world that contains it.
- Your default playlist is also saved **unencrypted**, in `config/minecraftiptv-client.json` on your computer. It is sent to the Minecraft server when you type `/iptv`, so only do that on servers you trust.
- The language and the subtitles are the same for everybody in front of the screen, except the language of live channels, which each player chooses.
- When nobody is close to a screen, or on the server, its stream is closed. Movies and episodes continue from the same position when somebody comes back.
- The server sends the video to each viewer, except for YouTube: expect 3 to 8 Mbit/s per player for HD.
- One account usually allows one stream at a time, so two screens with different channels need an account with two connections. Two screens on the same channel share one.
- Live channels must be MPEG-TS or unencrypted HLS. Movies can be MKV, MP4, AVI... with H.264, H.265 or MPEG video. AV1 and VP9 movies are not supported.
- Text (SRT, ASS...) and picture (PGS, DVD) subtitles inside movies and episodes work. Those of live channels do not.
- Update the server and every player to 1.5 together: with older versions, YouTube only works if the server itself can open the videos. Version 1.0 cannot talk to later versions, and older versions do not know YouTube.
- Only use playlists you have the right to watch and to show to others.

## Building

Needs a JDK 25.

```
./gradlew build                 # the mod is in build/libs
./gradlew runClientGameTest     # plays the test videos in a real game
```

The game test sometimes stalls on the title screen, in the startup of Fabric's test framework; stop it and run it again. Set `IPTV_TEST_PROVIDER` to `<server> <username> <password>` and `IPTV_TEST_COMMANDS` to for example `channel Some Channel;movie Some Movie` to try it with a real provider instead of the built-in one. `IPTV_TEST_PART=youtube` only runs the YouTube part, and `IPTV_TEST_YOUTUBE` set to searches or links separated by `;` tries the real site.

## License

MIT. The jar includes [FFmpeg](https://ffmpeg.org) (LGPL 3) and [JavaCPP](https://github.com/bytedeco/javacpp) (Apache 2.0).
