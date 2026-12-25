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
- **Charge alert on your phone** _(optional, new)_. Pair an iPhone or an Android phone and it gets a notification when the console is charged. See [Phone alerts](#phone-alerts).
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

## Phone alerts

Better Notifier can tell your phone that the console is charged. There is no account, no server to run and nothing to install from a store: the phone uses [a small web page](https://ilykitzv.github.io/BetterNotifier/) from this repository.

1. On the console, open **PHONE** and choose **PAIR A PHONE**. A code appears.
2. Scan it with the phone's camera and open the page.
   - **iPhone** (iOS 16.4 or newer): add the page to the Home Screen, open it from there and scan the code again.
   - **Android**: Chrome or Firefox is enough.
3. Turn on notifications and choose **Send to the console**. Both devices must be on the same Wi-Fi for this step; otherwise copy the code and use **PASTE CODE** on the console.
4. A test notification arrives. Pick the level that counts as charged: 80, 90, 95 or 100%.

To see the level at any time, open the page on the phone and choose **Check battery**. This works while both devices are on the same Wi-Fi; **CHECK FROM PHONE** on the console switches it off. If your router gives the console a new address, pair again.

You get one notification per charge, when the level rises to your threshold. The console must be switched on (sleeping is fine) and connected to the internet. If you limit charging in the system settings, choose a level at or below that limit.

One console is paired with one phone at a time.

## How it works

Better Notifier does not connect to Discord or any other chat service. It only uses what Android already shows in a notification.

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
| Internet                           | Check for updates when you ask for it; send the optional charge alert  |
| Keep awake                         | Finish sending the charge alert while the screen is off                |

Your notifications and messages stay on the console and are not saved to storage. Better Notifier uses the internet for two things only:

- **Updates**, when you press CHECK on the ABOUT page: it asks GitHub for the latest release.
- **The charge alert**, only after you pair a phone: it sends the console's model name and battery level, encrypted so that only your phone can read them, through the push service of the phone's browser (Apple, Google, Mozilla or Microsoft). That service can see when a message is sent and from which internet address, not what it says.

## Building from source

Requirements: JDK 17, the Android SDK, and a Thor with USB debugging enabled.

```sh
source scripts/env.sh
./gradlew assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

## Status

Version 1.2. Verified on the AYN Thor with Discord direct messages. Other chat apps use the same standard notification features and are expected to work, but have not been tested yet; group chats and server channels are untested as well.

## Author

ilyKitzv, 2026
