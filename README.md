# Split

Shared expenses for two: one list of who paid what, and one line saying who owes whom.

<p align="center">
  <img src="screenshots/1-feed.png" width="32%" alt="The list of expenses, with the balance on top">
  <img src="screenshots/2-new-expense.png" width="32%" alt="Adding an expense">
  <img src="screenshots/3-settle-up.png" width="32%" alt="Settling up">
</p>

Not on the Light Tool Library yet. In the meantime, you can [build it from source](#build-from-source).

## What it does

- **One balance.** At the top: "Sam owes you €23.50", "You owe Sam €12.00" or "You're even."
- **Add an expense in seconds.** The amount on a numeric keypad, then who paid and how to split it: 50/50, or all of it for the other person. A label and a date if you want them.
- **Settle up.** SETTLE fills in the repayment that brings the balance back to zero.
- **One currency**, chosen in Settings (euro by default). No conversion.
- **Share it with the other person, if you want.** In Settings, Sharing, show a code on one Light Phone and scan it with the other: both phones then show the same expenses and the same balance, each from its own side. Off by default: Split also works on a single phone.
- **Nothing more.** No account, no groups, no reminders, no notifications.

## Privacy

Your expenses, the two names and the currency are stored on your phone, in the tool's folder (visible in the Light Tool Manager, so they are part of its backups). There is no account, no analytics and no tracking.

As long as sharing is off, which is the default, the tool makes no network request at all.

### Sharing

When you share your expenses, the two phones exchange them through a small relay run by the developer of this tool on Cloudflare's free Workers plan. Its code is in [`relay/`](relay/).

- **End-to-end encrypted.** The share code holds a random group id and a random 256-bit key. The expenses are encrypted on the phone with AES-256-GCM before they leave; the relay only ever stores that encrypted copy and can't read it. The key never leaves the two phones (it is kept in the tool's private storage, not in the folder the Tool Manager backs up).
- **No account.** The relay knows a group only by its random id and a token derived from the key. It keeps nothing else: no phone number, no name, and its code writes no logs (Workers logs are turned off).
- **Short-lived.** A shared group nobody wrote to for 180 days is deleted from the relay. STOP on either phone deletes it from the relay and ends sharing on both phones; the code stops working, and each phone keeps its copy of the expenses.
- **Anyone with the code can see and change the expenses.** Show it only to the person you share with.

The tool asks for `INTERNET` and `ACCESS_NETWORK_STATE` (talking to the relay, sending changes made offline once the connection is back) and `CAMERA` (scanning the share code).

## Build from source

You need JDK 17 and the Android SDK, with `JAVA_HOME` and `ANDROID_HOME` set.

```bash
./gradlew :tool:testDebugUnitTest :tool:assembleDebug
```

The APK is written to `tool/build/outputs/apk/debug/`. To put it on a Light Phone III, see [sideloading](docs/sideloading).

## Built with the Light SDK

Split is a community tool for LightOS, not made by Light. Its code is in [`tool/`](tool); the relay used for sharing is in [`relay/`](relay). The rest of this repository is the [Light SDK](https://github.com/lightphone/light-sdk) it is built against; to make your own tool, start there.

## License

MIT, see [LICENSE](LICENSE).
