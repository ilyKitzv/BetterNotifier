# Better Notifier

Console-style notification toasts for the **AYN Thor** — read a message and answer it without leaving your game.

Better Notifier turns the notifications of the apps you pick into small toasts drawn over whatever is running. A toast from a chat app can be opened into a conversation view that uses both screens of the Thor: the chat on top, the reply field and keyboard below.

> **Built for one device.** Better Notifier is written specifically for the AYN Thor dual-screen handheld. Its layouts, the split reply view and the controller shortcut assume the Thor's two displays (1920×1080 on top, 1240×1080 below) and its built-in controller. It has not been tested on any other device.

## Features

- **Toasts over any app or game.** Pick which apps may show a toast; everything else stays quiet.
- **Reply from the toast.** Tap a toast to open the conversation, type an answer or send one of five quick replies.
- **Made for two screens.** In split mode the conversation fills the top screen while the input and keyboard sit on the bottom one. A one-screen panel is available too.
- **Controller shortcut.** A button combination of your choice (default `SELECT + R3`) opens the last conversation from anywhere and closes it again.
- **Several chats at once.** `L1` / `R1` step through recent conversations; each keeps its own history.
- **Two looks.** A modern style and a pixel-art retro style, each with a dark and a light theme.
- **Less noise.** Your own messages never raise a toast, and conversations you have read or answered are removed from the notification bar.
- **Offline-aware.** If the console has no connection, a reply is held back with a warning instead of being reported as sent.
- **Light on the console.** It waits quietly in the background and does no work until a notification arrives.

## Screenshots

### Toast styles

<p align="center">
  <img src="docs/readme/toasts.png" width="720" alt="Modern and retro toasts in dark and light themes">
</p>

### Conversation view

<table>
  <tr>
    <td><img src="docs/readme/reply-retro-dark.png" alt="Retro conversation view, dark theme"></td>
    <td><img src="docs/readme/reply-retro-light.png" alt="Retro conversation view, light theme"></td>
  </tr>
  <tr>
    <td align="center">Retro, dark</td>
    <td align="center">Retro, light</td>
  </tr>
</table>

### Settings

<table>
  <tr>
    <td><img src="docs/readme/app-style.png" alt="STYLE page"></td>
    <td><img src="docs/readme/app-reply.png" alt="REPLY page"></td>
  </tr>
  <tr>
    <td align="center">Style, theme, icon and opacity</td>
    <td align="center">Quick replies, shortcut and reply view</td>
  </tr>
  <tr>
    <td><img src="docs/readme/app-setup.png" alt="SETUP page"></td>
    <td><img src="docs/readme/app-about.png" alt="ABOUT page"></td>
  </tr>
  <tr>
    <td align="center">Permissions and test toasts</td>
    <td align="center">About</td>
  </tr>
</table>

## Installing

1. Copy the Better Notifier `.apk` file to your Thor and open it. Android will ask you to allow installing apps from that source.
2. Open **Better Notifier** and go through the **SETUP** page:
   - **Overlay permission** — lets toasts appear on top of games.
   - **Notification access** — lets the app see incoming notifications.
   - **Shortcut service** _(optional)_ — needed for the controller shortcut.
3. On the **APPS** page, pick the apps that may show toasts.
4. Press **TOP SCREEN** or **BOTTOM SCREEN** on the SETUP page to see a test toast.

**If a switch is greyed out:** Android blocks notification access and accessibility services for apps installed from a file. Open Android _Settings → Apps → Better Notifier_, tap the three-dot menu in the corner and choose **Allow restricted settings**, then try again.

## How it works

Better Notifier does not connect to Discord or any other service. It only uses what Android already shows in a notification.

1. A notification arrives from one of the apps you picked.
2. Better Notifier draws it as a toast on top of your game.
3. If you answer, your text is passed back to the app that sent the notification — the same way as replying from the Android notification bar. That app sends the message.

### Good to know

- A conversation can be opened and answered only after it has sent a notification since Better Notifier last started.
- The history shows what arrived in notifications, not the whole chat. It is kept in memory only and is gone after a restart.
- `SENT` means your reply was passed to the app, not that it was delivered.
- Apps without a reply option in their notifications (video or music apps, for example) get a toast but no conversation view.

## Privacy and permissions

| Permission                         | Why it is needed                                                       |
| ---------------------------------- | ---------------------------------------------------------------------- |
| Display over other apps            | Show toasts and the conversation view on top of games                  |
| Notification access                | See the notifications of the apps you picked                           |
| Accessibility service _(optional)_ | The controller shortcut, and opening the keyboard on the bottom screen |
| Network state                      | Warn you when you try to reply without a connection                    |

Better Notifier has no internet access. Your messages stay on the console and are not saved to storage.

## Building from source

Requirements: JDK 17, the Android SDK, and a Thor with USB debugging enabled.

```sh
source scripts/env.sh
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Status

Version 1.0. Verified on the AYN Thor with Discord direct messages. Other chat apps use the same standard notification features and are expected to work, but have not been tested yet; group chats and server channels are untested as well.

## Author

ilyKitzv, 2026
