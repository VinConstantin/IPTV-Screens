# Minecraft IPTV

A Fabric mod to watch the live TV, movies and TV shows of your own IPTV playlist on black concrete screens, together with the other players.

- **Any size**: build a wall of black concrete, from 1x1 to 64x64 blocks.
- **On-screen menu**: right-click the screen, from up to 64 blocks away, to browse and search. Everybody in front of the screen sees the same menu.
- **Movies and episodes**: pause, jump, resume where you stopped, next episode starts by itself.
- **Multiplayer**: the Minecraft server opens *one* connection to the IPTV provider and shares it with the players near the screen, so an account limited to one connection is enough for everybody.
- **Directional sound** that fades with distance.
- **Nothing else to install**: FFmpeg is included for Windows, Linux (x64, ARM64) and macOS.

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
3. Right-click the screen and choose something. The optional title starts something directly: a channel name, `movie:Some Movie` or `series:Some Show S01E02`.

While something is playing, right-click to show the controls. Hold sneak to use the item in your hand instead, for example to place a block on the screen. Breaking a block of the screen removes it.

### Commands

All of them act on the screen you are looking at.

| Command | |
|---|---|
| `/iptv channel <name>` | Watch a channel |
| `/iptv movie <name>` | Watch a movie |
| `/iptv series <name> [S01E02]` | Watch an episode, the first one by default |
| `/iptv search <text>` | Search everything, with clickable results |
| `/iptv play`, `pause`, `stop` | `stop` goes back to the menu |
| `/iptv seek <1:23:45, 90, +30 or -30>` | Jump inside a movie or an episode |
| `/iptv next`, `prev` | Next or previous channel or episode |
| `/iptv menu`, `info` | |
| `/iptv refresh` | Download the playlist again |
| `/iptv remove` | Remove the screen, not the blocks |

## Settings

**Each player** has their own settings, in Mod Menu or with the `K` key: volume, hearing distance, directional sound, mute in background, quality, picture fit, brightness, video distance, number of screens at once and buffer.

**The server** reads `config/minecraftiptv-server.json` when it starts:

| Setting | Default | |
|---|---|---|
| `setupPermissionLevel` | 2 | Permission level to create and remove screens |
| `channelPermissionLevel` | 0 | Permission level to use screens; 0 is everybody |
| `maxScreenSize` | 64 | Largest side of a screen, in blocks |
| `maxViewDistance` | 128 | No video is sent to players further than this |

Permission mods can use the nodes `minecraftiptv:setup` and `minecraftiptv:use` instead of these levels. The owner of a singleplayer world can always do everything.

## Good to know

- The account is saved **unencrypted** in the world folder, in the saved data of each dimension. It is never sent to the players, but do not share a world that contains it.
- The server sends the video to each viewer: expect 3 to 8 Mbit/s per player for HD.
- One account usually allows one stream at a time, so two screens with different channels need an account with two connections. Two screens on the same channel share one.
- Live channels must be MPEG-TS or unencrypted HLS. Movies can be MKV, MP4, AVI... with H.264, H.265 or MPEG video. AV1 and VP9 movies, and subtitles, are not supported.
- Only use playlists you have the right to watch and to show to others.

## Building

Needs a JDK 25.

```
./gradlew build                 # the mod is in build/libs
./gradlew runClientGameTest     # plays the test videos in a real game
```

The game test sometimes stalls on the title screen, in the startup of Fabric's test framework; stop it and run it again. Set `IPTV_TEST_PROVIDER` to `<server> <username> <password>` and `IPTV_TEST_COMMANDS` to for example `channel Some Channel;movie Some Movie` to try it with a real provider instead of the built-in one.

## License

MIT. The jar includes [FFmpeg](https://ffmpeg.org) (LGPL 3) and [JavaCPP](https://github.com/bytedeco/javacpp) (Apache 2.0).
