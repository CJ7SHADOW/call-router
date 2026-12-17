# Call Router

Picks the line for every call dialed from the regular Android phone app: **T-Mobile cell**, **Google Voice**, or **Groundwire** (home PBX: AmateurWire, Hams Over IP, Mom & Dad's line, BulkVS hamshack line). It's a modern take on the old Google Voice companion dialer apps, built on Android's call-redirection API (Android 11+).

## Install

Every push to `main` builds an APK through GitHub Actions. Download the newest `CallRouter-N.apk` from **Releases** on your phone and install it. Builds are all signed with the same key (`ci-debug.keystore`), so each new one installs over the last.

## First run

1. **Make Call Router the call-routing app** (Android asks for confirmation).
2. **Grant phone & notification permissions.**
3. **Allow "Display over other apps".** Without it, Google Voice calls show up as a tap-to-call notification instead of opening Google Voice directly.
4. **Groundwire account.** This is picked automatically. Groundwire must have *Enable placing calls through native dialer* turned on, and its active account must be the **home PBX**.
5. **Dry run** is on for a fresh install. Calls go out on the cell line unchanged, and a notification says what would have happened. Turn it off once the routes look right.

## Routing order

| # | Rule | Result |
|---|------|--------|
| 0 | Force prefix `**` / `*0` / `*1` + number | Google Voice / Cell / Hamshack |
| 1 | Contains `*` or `#`, or is N11 (211–911) or 988 | Untouched |
| 2 | Matches a Groundwire dial pattern (FreePBX syntax, matched exactly as dialed; `05+NXX` style adds a prefix) | Groundwire |
| 2b | Any other number of 3 digits or fewer | Untouched |
| 3 | International (`+` other than +1, or `011…`) | Cell |
| 4 | Not a full 10-digit US number | Untouched |
| 5 | Contact override | Cell / Google Voice / Hamshack (`9` + number via Groundwire) |
| 6 | Google Voice area codes (default 256, 938) | Google Voice |
| 7 | Cell area codes (default: Virginia) | Cell |
| 8 | Everything else | Default line (Cell) |

Default Groundwire patterns: `05.` AmateurWire, `05+NXX` / `05+[1-5]XXX` / `05+6711` bare AmateurWire extensions (05 added), `09.` Mom & Dad's line, `9NXXNXXXXXX` BulkVS, plus the Hams Over IP patterns from the home PBX outbound route.

## One-call overrides

- **Force prefix in the dialer:** `**` + number → Google Voice, `*0` + number → Cell, `*1` + number → Hamshack (BulkVS). The prefix is removed before the call goes out. Carrier codes like `*67` aren't affected.
- **Call with…:** long-press the Call Router icon → *Call with…* → pick a contact → pick a line. Sharing a contact to Call Router, or choosing Call Router for a `tel:` link, opens the same picker.
- **Quick Settings tile "Call routing":** tap to switch routing off (every call on cell) or back on.

## Google Voice dial-in (carrier quality)

Under *How Google Voice calls go out*, pick **Dial-in** (always) or **Auto** (Google Voice app on Wi-Fi, dial-in on cellular). A dial-in call goes out on T-Mobile to your own Voice number, and Android sends the menu keys after it connects. The default sequence is `{gv},*{pin},2{num}#`: wait for the answer, `*` to skip your greeting plus PIN + `#`, wait, then `2` (place a call) followed straight away by the number + `#`. Call volume is turned down while the menu plays (it can't be fully muted) and comes back before the number is sent. Each comma is a pause of about 3 seconds. **Test dial-in** places a real call so you can hear whether the keys line up. The PIN is stored on the phone only, in the app's private settings.

## Google Voice hand-off

The call is cancelled and its number is passed to the Google Voice app. For 15 seconds after a hand-off, the next outgoing call goes through unrouted, so Google Voice's own carrier call (if it makes one) isn't routed in a loop. The **Try Google Voice hand-off** button in the app shows which call link Google Voice accepts.

Only one app can hold the call-routing role. Once Call Router holds it, turn off Google Voice's own "make calls with Voice" dialer integration so the two don't compete.

## Rules self-test

```
javac -d /tmp/t app/src/main/java/com/kg4bhr/callrouter/{RouteEngine,Defaults}.java tools/RouteEngineTest.java
java -cp /tmp/t com.kg4bhr.callrouter.RouteEngineTest
```
The same test runs in CI before every build.
