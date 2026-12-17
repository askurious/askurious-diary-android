# Askurious diary app (Android)

The app for diary surveys of [Askurious](https://askurious.de) (German: Tagebuchstudie; experience sampling).
Participants join a study with its QR code or join code, answer the entry part once, and then get the prompts of the study's modules as notifications, or start a report themselves.
Server side in the [Askurious](https://github.com/askurious/askurious) repository: `app/diary/base.py` (the study and its prompts), `app/diary/api.py` and `app/diary/api_page.py` (the interface of the apps).

## How it works

- **No account.**
  Joining returns a random secret per study; the app keeps it in its private storage (no backup) and sends it as a bearer token.
  The server keeps only its hash, and the app sends no device id, so two studies on one phone cannot be linked.
  Nothing of the app goes into cloud backups or to a new phone (`allowBackup="false"`, `res/xml/data_extraction_rules.xml`).
- **Only servers of Askurious.**
  A join link (QR code, App Link, a link another app hands over) names its server, but the app asks only a server of Askurious or of one of its brands: `askurious.de`, `ask.askurious.de`, `polltergeist.de`, `ask.polltergeist.de` (`KNOWN_SERVERS` in app/build.gradle.kts, `Api.isKnown`; a debug build also the Flask server on the computer).
  The link of any other server is refused with a message naming it, before that server is asked anything; a new brand or instance is added to the list in the build.
  Every call checks the server again, not only joining (`Api.call`, `Api.download`): a stored study whose server is no longer on the list gets neither its secret nor anything else. No call follows a redirect (it may lead to any site; the API and the files of the server never answer with one) or reads from a cache, and an address with a user part (`https://server@elsewhere/`) is not the server's.
  A join code and a module key go into an address only when they are one (`Api.validCode`: lowercase letters and digits, one hyphen; `Api.validModule`); the code of a link is checked too, so `https://<host>/j/..` is no join link.
- **No shared cookies.**
  Each entry starts with empty WebView cookies, web storage and cache (`EntryActivity`), so the session cookie of one study never travels with the entry of another.
  They are emptied again when the entry ends (end page, answer saved without a connection) and when its screen goes, and the WebView is destroyed with it, so the session cookie does not stay on the phone after the entry.
  The WebView's cache is emptied with them. An entry swiped away or ended by the system never closed its screen: what it left goes when the app is next opened, and when a study is removed or its answers are deleted, unless an entry is open or waits in "Recents" (`EntryActivity.clearWebData`; that one opens again where it was). Cookies of other sites inside a page are refused, and a page loaded over https loads nothing over http.
- **Permissions.**
  Without notifications no prompt arrives, and without "Alarms & reminders" it may come late: the start page shows a notice for each right below its heading, read again whenever the app comes back to the front (from the system settings, the dialog, an entry).
  Once the system no longer shows its dialog (denied twice), or the permission is there but the app's notifications are switched off, the notice's button is "Allow in settings" and opens the app's notification settings (`notifyNotice`).
  A notification category switched off counts only for the studies that use it (`studyChannelOff`): a study with sound uses `prompts`, one without `prompts_silent`. Such a study's card and page say that its notifications with (or without) sound are off, that open short surveys can still be answered there, and offer "Switch on in settings", which opens that category's settings (`Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS`); the categories are read again whenever the app comes back to the front.
  Both notices stand in one block in the error colours right below the heading, above the study cards, with a button per missing permission (the most important one filled), gone while all is well (`Readiness`); a notice that a newer app version is needed is neutral and comes below it.
  After the first join (once per phone), a step "So that short surveys arrive on time" explains both permissions and asks for one after the other; a third, optional point opens the phone's list of the battery optimisation (`Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`, which needs no permission; the app never sends the direct request `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`), since some makers' battery managers stop exact alarms. The start page offers it too while its notice shows.
  While notifications are off, a running study's card says "Notifications are off. You can answer open short surveys here." and leaves out the time of the next short survey; while "Alarms & reminders" is off, it says "about" before that time (Android may ring a few minutes late).
  The camera (QR code) is asked for by the app itself before the scanner opens; refused, the join screen points to the join code, and once the system shows no dialog any more the button opens the app's settings.
  A scanned QR code that holds no join code (another link, other text; `scannedJoinCode`) is not looked up: the join screen says so below the scan button, which then reads "Scan again", and a code already typed into the field stays.
  "Alarms & reminders" exists from Android 12 on: on older phones the step leaves its point out and numbers the others on.
- **Lock screen.**
  Notifications are private: the lock screen shows only "Askurious – A short survey is waiting", never the title of the study or the researchers' notification text.
- **Thin shell.**
  The questionnaire pages are the participant pages of Askurious in a WebView (`EntryActivity`), opened with an address the server makes for each entry (the server accepts it for a few hours, `ENTRY_SECONDS`).
  A release build opens only addresses of its own server (`Api.absolute`); the bridge `AskuriousApp` counts only while the page is the server's (or the kept page under its address); the WebView reaches no files or content providers of the phone, autofill stays out, and the entry screen allows no screenshots (`FLAG_SECURE`).
  On the server's pages the bridge is a message channel that only the main frame of the study's server reaches (`WebViewCompat.addWebMessageListener` with that origin; a script at the start of each page offers participant.js the same `window.AskuriousApp.done()` and `.offlineSubmit(json)`); only the kept page (which loads nothing from any other origin) uses `addJavascriptInterface`. A WebView too old for the message channel (no `WEB_MESSAGE_LISTENER` or `DOCUMENT_START_SCRIPT`) opens no page of the server: the entry asks to update Android System WebView and offers "Try again" (the interface would reach every frame of the page).
  The start page, a study's page and the join screen show titles of studies: from Android 13 they leave no picture in "Recents" (`setRecentsScreenshotEnabled(false)`, screenshots stay possible), before that `FLAG_SECURE`; "About" and the licence texts keep theirs.
  The questions before leaving, removing, deleting and joining again, the dialog of the quiet hours (with its draft) and that of a home-screen shortcut stay open when the phone is turned; nothing they ask runs again by itself.
  The short messages after an action (left, removed, deleted, answers sent) are snackbars that go after a few seconds (longer while TalkBack runs), one after the other; an error stays longer and can be closed (`MessageHost`, `Say`).
  "Join" and the questions before leaving, removing or deleting take a touch only while no window of another app lies over them (`filterTouchesWhenObscured`, `GuardAgainstOverlays`; Android 12 and later block such overlays themselves).
  An open entry is listed in "Recents" as its own task, so that it survives a switch to another app, but without a picture of the page (`setRecentsScreenshotEnabled(false)`, `FLAG_SECURE`).
  Links to other sites open in another app (https, mail and phone links only; a web link as a browser hands it over, `CATEGORY_BROWSABLE`) and only when the participant tapped them on the page itself: a script or a frame opens neither the browser nor the dialler. Turning the phone keeps the page and what was typed.
  **Microphone and location per study.** The phone's permission counts for the whole app, so the app asks once per study, naming it, before a page gets the microphone or the location ("Allow this study to use the microphone?"); the answer is kept with the study on the phone (`Study.allowMicrophone`, `allowLocation`; nothing a server sends sets them), and the study's page lists what is allowed with a button to take it back. Only then comes the phone's own permission dialog. "Don't allow" is not kept: the next question asks again.
  **What the system keeps of an open entry.** Android keeps the saved state of a screen outside the app. The entry's one-time address and the draft of the open page go there only sealed (AES-GCM under the Keystore key, bound to the entry; sealed off the main thread, opened before the page is shown again), of the page only a hash; once the answer is saved or the end page reached, they are taken out (`EntrySession.keep`).
  A touch on the questionnaire counts only while no window of another app lies over it; the QR scanner leaves no picture in "Recents" and runs in a task of its own.
  The back gesture does what the questionnaire's own "Back" button does where the page has one: the app presses that button (`button.p-back` of `participant/_nav.html`, `EntryActivity.PAGE_BACK`), so the server goes one page back as it allows it. It never steps back in the WebView's history (that dropped the input of the open page unasked). On a page without "Back" (the first page, a page after a quota check, the kept page, a page still loading) it asks "Leave the questionnaire?" first; on an error, the end or a saved answer it closes the entry, as the X at the left of the top bar does.
  An error that asks to contact the researchers (the study is unavailable, stored answers cannot be read) shows the study's contact with its actions, when the study has one.
  Once the end page is reached (`AskuriousApp.done()`), its thanks stay in view with a bar "Done" below them that closes the entry, as the X does.
  With input on the open page, and online from the second page on, the app asks "Cancel this entry?" first and says whether the entry can be continued later (the server keeps the pages sent and opens the same entry again while it is open) or, on a kept page without a connection, that everything entered is lost.
  Notices of the entry (restored answers, a permission the page needs, a failed save with "Save again") are banners between the top bar and the page, never over its questions; the first two can be closed.
  A bar under the top bar shows a page loading; a page that does not load (no connection on the way) shows the app's own message with "Try again" instead of the browser's error page, and the first page of a module that can be answered offline falls back to the kept page.
  The notification of a prompt stays until its entry has loaded (it is not cleared by the tap), so an entry that failed for want of a connection can be opened from it again; an error that may pass ("No connection", a fault of the server) offers "Try again".
  The app itself does the study list, joining, the schedule, the notifications and the sync.
- **Look of the study.**
  The server sends the colours of a study's participant pages with the study and on the join screen (`"look": {"colors", "colors_dark", "radius"}`, server `diary.look_json`).
  The study card, the bar above an entry (and the screen before its page has loaded) and the join screen, once the study is found, take them (`StudyTheme`): page colour, text, accent, border, corners.
  The border of controls (fields, outlined buttons) is darkened to a contrast of 3:1 where the look's is lighter (`outline`); the edges of cards and the dividers keep the look's own border colour, as the web pages draw them (`outlineVariant`).
  A look that follows the device has a dark palette (`colors_dark`), shown while the phone is dark; a fixed look stays the same, as its pages do.
  The status bar takes light or dark icons for the look's background. Without a look (an older server) the app shows its own look; the rest of the app (start page, notices, about) always does.
  The app's own look is the standard look of the participant pages, light and dark (`Look.DEFAULT`, the values the server's `look_json` gives for "askurious" and "askurious-dark"); every colour role of Material 3 is set from a look's colours (`StudyTheme`), so no purple default shows, and the window and the splash screen take the page colour (`res/values*/colors.xml`, `themes.xml`).
- **Screens.**
  The start page lists the studies that still ask something (running, not yet begun, paused, an open exit questionnaire) and below them, under "Ended", the others; each card shows the title, the state with an icon, the next short survey ("today, 09:40", "tomorrow, 08:15" or the date, in the phone's 12 or 24 h format; "about" without exact alarms) and what to do now.
  A day after the study period while the server still says "active" shows "Study period over – updating …", never "Day 17 of 14"; a finished study with an open exit questionnaire asks for it instead of thanking (`StudyStatus.kt`).
  Tapping a card opens the study's page: study period, what is asked, quiet hours, waiting answers, and apart from the rest leaving or removing and deleting the answers, each with a question first and a short message afterwards. The title of the study stands once, in the top bar of its page.
  The screens (start page, study page, joining, the permission step, about, licence texts) are destinations of Navigation Compose with type-safe routes (`Route` in `Routes.kt`, the graph in `MainActivity.App`, each screen in a file of its own: `HomeScreen.kt`, `StudyScreen.kt`, `JoinScreen.kt`, `ReadyScreen.kt`, `AboutScreen.kt`).
  The back stack is saved with the activity: the back gesture goes one screen back, and turning the phone or a change of language or dark mode keeps the screen and what was typed.
  A new screen slides in a little and fades in; the back gesture shows the screen below before it goes back (predictive back, Android 14 and later; `enableOnBackInvokedCallback` on `MainActivity`).
  A join link (App Link `https://<host>/j/<code>` of the four servers of Askurious; the app has no scheme of its own, since `askurious://join/<code>` could not be verified and another app could have registered it too) is a deep link of the join screen and opens it on top of the screens shown, also while the app runs; the shortcut of a report opens the study's page through the navigation when the report cannot start now (the entry itself and the notifications open `EntryActivity`, a task of its own).
  "Join study" is the floating button of the start page; every other screen has a back arrow at the left of its one-line top bar (`PageHeader`), an entry an X. The heading of a new screen takes the focus, so that TalkBack names it.
  While study information is being looked up, the back gesture and top-bar arrow cancel the lookup immediately; late responses cannot replace a newer lookup. Once enrolment starts, back waits until its result and access key have been stored. The result of a join is read by `App`, so its entry questionnaire still opens if that screen went meanwhile.
  The start page keeps the last successful full sync time on the phone, shows failed updates, and offers another update. A module is marked ready offline only if its cached questionnaire and required resources are usable.
  Transmission receipts distinguish answer time from server-confirmation time, with seconds, and retain the module name and review status. Existing receipts without an answer timestamp still display their confirmation time. Contact details can be copied; recognised mail, phone and web addresses open the corresponding app only after a tap, with a copy fallback when no app is available.
  On a wide screen (landscape, tablet) a page is one column of at most 640 dp in the middle; from 840 dp on (window size class "expanded") the list and a study's page stand side by side.
  The version of the app and when it was built stand under "About the app", not on the start page.
- **Schedule on the phone.**
  `Schedule.kt` computes the prompts of the fixed and random modules in local time; the server computes the same times for the export and to check that a prompt was due (`diary.prompts`).
  One exact alarm at a time (`Alarms.kt`), set again after a reboot, an update, or a change of time or time zone.
  No push service: `SyncWorker` fetches each study every 6 hours.
- **Random prompts.**
  A module with the trigger `{"t": "random", "per_day", "windows", "min_gap", "weekdays"}` is prompted like a fixed one (notification, expiry, reminder, answering without a connection), but its times are drawn per person and day (`RandomTimes.kt`): SplitMix64 over a state from the person's `seed` (sent by `POST /study`), the module key (FNV-1a 64) and the day, in unsigned 64-bit arithmetic, bit for bit the server's `diary.random_times`.
  The free minutes of the day (the windows without the quiet hours) are cut into `per_day` equal slots, each draws one minute at least `min_gap`/2 from its edges.
  All times are local times of that calendar day: a window 20:00–02:00 gives early-morning times of the same day.
  `app/src/test/resources/diary_random_vectors.json` is the server's `tests/diary_random_vectors.json`, unchanged; `RandomTimesTest` checks every case.
- **The same prompts as the server.**
  The server checks with its own list (`diary.prompts`) that a prompt was due, so the app's `Schedule.prompts` must give exactly that list.
  `app/src/test/resources/diary_schedule_vectors.json` is the server's `tests/diary_schedule_vectors.json`, unchanged: studies as `POST /study` sends them (fixed and random modules, weekdays, days of a module, quiet hours changing during the study, pauses, both changes of summer time, a zone far from Berlin) with the prompts the server computes for them; `ScheduleVectorsTest` checks every case.
  When the server's rule changes, it regenerates the file (`python tests/test_diary_app_contract.py --update`), and the copy here and `Schedule.kt` change with it; the server's test compares both copies when this repository lies next to it.
- **Update request.**
  `POST /study` sends `"min_app_version"` (the server's `DIARY_MIN_APP_VERSION`, 0 = every version).
  When a study asks for a newer version than the running `versionCode`, the start page asks the participant to update the app (button to its Play Store page); the app goes on working meanwhile.
  `versionCode` is the number of minutes since 2026-01-01 00:00 UTC at the build (`appVersionCode` in `app/build.gradle.kts`; a CI may set it with `-PversionCode=<n>`), `versionName` "0.1.<that number>", so every later build is newer, also one built without Git (the commit count gave a shallow clone or a source archive versionCode 1).
  The build stops when the code is not above `askurious.lastPublishedVersionCode` in `gradle.properties` (68, the last commit count used as a code); raise that value when a higher code is published by other means. A `DIARY_MIN_APP_VERSION` on the server is a code of this kind from now on (418000 and more for builds from 2026-10-19 on).
- **Summary, study page.**
  The card shows below the title the researchers' short summary (`"summary"` of `POST /study`), the day, the next question and the buttons to answer (entry survey, reports, exit survey; only the most urgent open short survey as a filled button).
  Tapping a card opens the study's page: the summary, the study period (start and end, or "open, until the researchers end the study"), what is asked, the next question, the quiet hours, the notification sound, a home-screen shortcut and leaving or deleting.
  Leaving asks first; once left, the app asks whether the answers should be deleted too, says kindly that keeping them still helps the research, and offers "Keep my answers" as the first choice.
- **Open-ended studies.**
  `"open_end": true` with `"last_day": null`: prompts go on until the researchers end the study (`Schedule.prompts`); the card shows "Day x" instead of "Day x of n", the join screen "Duration: open-ended" (`public_json` sends `"open_end": true`, `"period_days": 0`).
- **Reporting at any time.**
  A self module (`"t": "self"`) and a fixed or random module with `"self": {"label", "max_per_day"}` (prompted and also started by the participant) get a button on the card while their days run (`Module.selfTrigger`, `Study.selfModules`); a self-started entry goes without `due`, and the daily limit counts only self-started answers.
- **Home-screen shortcut.**
  For a running study with a module the participant starts, the study's page offers "Add to home screen" (`Shortcuts.kt`, a pinned shortcut).
  The home screen is seen by others: the label is the report's label by default, never the study's title, and the participant can change it before adding it.
  The shortcut opens the app with `de.askurious.app.action.REPORT`; the app reads the study from its sealed store off the main thread, and the entry starts only while the study runs and the module may be started today (at the study's own server, as any entry), otherwise the app opens on the study's page. The shortcut's intent carries a random token kept only in the app's private storage; an intent of another app without it only opens the app (shortcuts pinned by older versions get the token at the next sync).
  When a study is left, ended, finished, removed or its answers deleted, its shortcuts are disabled (the app cannot take a pinned shortcut off the home screen).
  The id of a shortcut and its intent name no study: the system and the launcher keep both outside the app. A new shortcut gets a random id; which study and module it stands for is a sealed list in the app (`Shortcuts.targets`), emptied of a study when it goes. Shortcuts pinned by earlier versions keep their id (`report|<code>|<module>`, the id of a pinned shortcut cannot change) and go on working.
- **Notification sound.**
  On by default, switched off per study on the study's page; kept only on the phone (`Study.sound`, never sent, kept over a sync by `Sync.merged`).
  The sound of a notification channel cannot change once it exists, so the choice picks the channel: `prompts` (the phone's notification sound) or `prompts_silent`.
- **Quiet hours.**
  A study with a random module shows its quiet hours on its page; "Change quiet hours" opens a dialog with the switch "Use quiet hours", from and to, saved with "Save". Switched on with the same time for from and to, "Save" is not available and the dialog says that start and end must differ and that the switch turns quiet hours off (`Quiet.draftValid`). They keep the random prompts out of that time, never the fixed ones.
  `POST /study` sends a change (`"quiet": ["22:00", "07:00"]` or `null`), the server keeps it from the person's next day on and answers with the whole history (`"quiet": [{"from", "q"}]`); the app uses exactly that history, the entry of the last `from` on or before a day (`QuietFrom.on`, the server's `quiet_on`).
  Without a connection the change waits as `quietPending` (valid from the day after it was set, by the server's rule) and goes with the next sync.
- **Reminder.**
  A fixed or random module with `reminder` > 0 gets a second notification that many minutes after the prompt, from the same one alarm (`Schedule.nextMoment` takes the earlier of the next prompt and the next reminder).
  It is posted only if the prompt is still open and was neither opened nor answered without a connection (`PromptLog`, a list of the prompts of the last three days on the phone), under the prompt's notification id (it replaces the first one) and with the same neutral lock-screen version ("Reminder: a short survey is still waiting"); unlocked, it shows the researchers' text after "Reminder:" (or that neutral text when they wrote none).
  Tapping it sends `"reminded": true` with the entry, and the time of the first notification as `notified`.
- **A late alarm.**
  Without the permission "Alarms & reminders" (not granted by default from Android 14) the alarm is inexact and rings minutes late; Doze may delay it further.
  When it rings, every prompt and reminder from the alarm's moment up to now is posted, not only those of its very moment, as long as it is open and was neither opened nor answered (`Alarms.ringing`, at most 24 hours back); and when the alarm is set anew (`Alarms.rearm`: start of the app, a sync, a join) after its moment but before it rang, what it was set for is posted first (`PromptLog.armedFor`, the moment of the alarm set last). `PromptLog` keeps a prompt and its reminder from being posted twice; a prompt posted after its reminder's moment gets no reminder. Prompts the phone never set an alarm for (those earlier on the day a study is joined) are not posted.
  While "Alarms & reminders" is missing and a study runs, the start page says so with a button to the setting, also next to the notice about notifications.
- **Time zone.**
  A change of the time zone or of the clock sets the alarm anew and starts a sync at once (WorkManager, waiting for a connection), so the server learns the new zone without waiting for the next periodic sync; the server applies it from the person's next day, as before.
- **Answering without a connection.**
  For a module with `offline: true` each sync of a running study fetches its page (`POST /offline/<module>`, at most every 15 minutes) and the `/static/` and `/media/` files it names, also those named by its style sheets (`OfflinePages`, in the app's files directory, at most 10 MB per file).
  When an entry finds no network, a prompt still open or a self-started module under its daily limit opens the kept page in the WebView; the page's own files come from the phone (only those the opened page names), any other request fails. The page itself is loaded under the server's address and answered by the app from the phone, with a Content-Security-Policy as in the iOS app (`EntryActivity.KEPT_PAGE_POLICY`: its own scripts, styles, pictures, media and fonts, no connection, frame, plugin, form target or base address); `data:` and `about:` load as they are only in the main frame. A kept page that does not load shows the app's own error state with "Try again".
  `participant.js` hands the filled form to `AskuriousApp.offlineSubmit()`, and the app queues it (`AnswerQueue`) and says it will be sent.
  The next sync, and a one-time WorkManager job that waits for a connection, sends it with `POST /offline`; the study card shows how many answers are waiting, with the link "Answer transfers" while any wait (the receipts of those sent are on the study's page).
  "Transfer answers" in that dialog shows only while answers wait; it closes the dialog and a snackbar says how many were sent and how many still wait.
  Each answer goes with its `"uuid"` (made when it was queued): the server stores an answer that arrives twice (a timeout after it was stored, two syncs) only once and answers as the first time.
  Only one sync runs at a time in the app (`Sync`, one lock for the sync on opening, the periodic one, the one after an answer and the one after an entry).
  An answer leaves the queue only after the server confirms `stored` or `review`, or the participant explicitly discards it ("Discard answer" in the dialog "Answer transfers", which names the reason of the refusal in plain words). Refusals and expired answers stay encrypted on the phone for clarification; transient failures are retried.
  A `daily_limit` refusal retains the original for clarification and the study page says so.
  A 401 or 409 `paused` retains the answer indefinitely and waits for the next regular sync (`AnswerQueue.afterRefusal`).
  If the server refuses an answer while its clock and the phone's differ by more than five minutes (from the `Date` header of its answers), the answer stays and the app asks to set the phone's clock right, with a button to the phone's date and time settings.
  Offline queue changes use checked synchronous disk commits on an I/O dispatcher before showing “Saved”. A failed write keeps the filled questionnaire open; unreadable queues cannot be overwritten by later answers. Removing a study or deleting its answers still works with an unreadable queue (its rows go once the queue can be read again), and the start page offers “Discard unreadable answers” once, above the study cards, which deletes the queue after a confirmation so that new answers can be kept again. A submission identifier survives activity recreation to make a repeated local save idempotent.
  The queue uses private SQLite storage (`answers.db`), one encrypted row per UUID. Forms, module names, timestamps and refusal details remain AES-GCM sealed with row-bound associated data; study/module/prompt/UTC-day indexes are HMAC tags with a random key stored only in encrypted form. Indexes reveal equality and row counts, not the original identifiers or times. Daily limits query only the UTC days intersecting the requested local day, preserving timezone and daylight-saving semantics without decrypting old history. Individual acknowledgements delete one row without rewriting other answers, and sync looks up delivery state by UUID. The legacy encrypted JSON queue is imported in one transaction before its preference is removed; a committed migration marker prevents old answers from reappearing after a crash. Corruption fails closed without SQLite's automatic database deletion. Queue and receipt reads for prompt buttons and transmission dialogs run on an I/O dispatcher. Downgrading to an app predating this storage migration is unsupported; never uninstall or clear app data while unconfirmed answers remain.
  The entry part is always answered online.
- **Paused by the researchers.**
  `POST /study` may answer `"status": "paused"`: the card says "Paused by the researchers", there are no prompts or reminders, and the self-started modules are hidden; leaving stays possible.
  `"pauses": [["2026-10-25", "2026-10-27"], ["2026-11-02", null]]` lists the paused days (local dates, both included; `null` = still paused): no prompt, fixed or random, on those days, also after the person is active again (`Study.pausedOn`, `Schedule.prompts`).
  `"ended"` can also mean the researchers ended this person's study early; the card says the same "The researchers have ended this study".
- **Exit questionnaire.**
  `"exit": {"name", "open", "until"}` (or `null`): the server sets `open` after the person's study period is over (finished or ended), until `until`, and only while it is not answered.
  While it is open the card shows a button with its name (default "Exit survey", German "Abschlussbefragung"), which opens the entry with `POST /entry {"module": "exit"}` (no `due`; always online, never from a kept page).
  Its notification names the last day it can be answered when the server sends `until`.
  One notification at 10:00 local time on the day after `last_day` (`Schedule.exitAt`), or at the next sync if that moment has passed and it is still open; `PromptLog` remembers that it was notified (or opened from the card), so it comes only once.
  A finished or ended study with an exit questionnaire is synced until it is answered or `until` has passed (`Sync.wanted`); once answered the server sends `open: false` and the button goes.
- **Fast-forward test persons.**
  `"clock": {"t0", "factor"}` (or `null`) marks a test person for whom one study day passes in 24 h / `factor` of real time (×144: 10 minutes).
  Everything the app computes for such a study is in the virtual time v = t0 + (real − t0) · factor (`Clock.virtual`, `Study.now`, `Study.today`): dates, first and last day, day index, fixed and random prompt times, quiet hours, weekdays, expiry and reminder minutes, the exit notification, and "Next question" and "Day x of n" on the card; the zone stays the phone's.
  The one alarm rings at the real moment t0 + (v − t0) / factor, rounded up (`Clock.real`, `Prompt.ring`).
  Every time sent to the server (`due`, `notified`, offline `started` and `completed`) is virtual epoch milliseconds.
  The card shows a small neutral "Fast-forward ×144" badge (TalkBack: "Fast-forward, 144 times"). Studies without a clock are unchanged.
- **Server answers.**
  A 401 (`unauthorised`: the server does not know the secret, study deleted) ends a study only if it keeps coming for more than three days (`Study.unauthorised`); any answer of the server clears it.
  429 (`limit`, the rate limit) and 5xx never change a study; 409 `daily_limit` is today's limit of a self-started report.
  Leaving marks the study as left at once, also while a sync runs (a sync that ends afterwards keeps it, `Sync.merged`), and sends `/leave` then or at the next sync (`leavePending`).
  An answer of the server the app cannot read (a date or a module of a newer kind) costs only that part, never the app; damaged storage is skipped, not crashed on.
  Bringing the app to the front syncs at most every five minutes and never while a sync runs (`Sync.allIfDue`).
- **Joining again.**
  Joining a study that is still on the phone (after leaving it, or with a test or invitation code) asks first ("Start a new participation?", the details behind "Learn more"): a new participation gets a new secret, and the earlier answers can then no longer be deleted in the app.
  If the participant goes on, the earlier participation is closed with its own secret (its waiting answers are sent, a running one is left) and then removed from the phone (`Sync.rejoin`): nothing of it goes to the new person.
  A personal code someone already joined with is different: the server answers `"rejoin": true` and connects this phone to that same participation with a new secret (the phone used so far loses access); the app asks nothing, and opens the entry questionnaire only while it is not done.
  Whether such a code connects at any time or only after the researchers released it is set on the server; otherwise it answers `"used"`, and the app says to ask the research team.
- **Deleting answers.**
  While a study runs, its page has one way out, "End participation …": its dialog offers "Keep answers and end" (the leave, see above; answers still waiting are sent first) and "Delete answers and end", in the error colour.
  After the end the page offers "Remove from list" and "Delete my answers", both in the error colour, since neither can be undone.
  Deleting calls `POST /api/diary/v1/erase`: the server deletes all answers of this person in this study and the person; the app then removes the study.
  Deleting or removing a study from the list also deletes its queued answers, its kept pages and the log of its prompts.
  "Remove from list" asks first: with the study its secret goes, so its answers can no longer be deleted through the app; the question says so, and says when the exit questionnaire is still open.
- **What stays on the phone.**
  The studies with their secrets, their look (colours), the seed of the random prompts, the quiet hours, the pauses, the exit questionnaire, a fast-forward clock and whether its notifications ring with a sound; the labels of home-screen shortcuts are kept by the launcher; the log of the prompts of the last three days (notified, opened) and whether the exit questionnaire was notified; the kept pages of offline modules while the study runs (dropped when it ends, is left, or the module is no longer offline); answers given without a connection until the server confirms storage or the participant explicitly removes them; expiry and refusal never delete the original.
  Besides, whether the app asked for the notification and the camera permission once (to tell a first request from a refusal for good), whether the step for the permissions was shown, and the random ids of refused answers whose notice the participant closed (so that it stays closed until another answer is refused).
  All of it in the app's private storage, in no backup.
  Studies (with titles, schedules and secrets), queued answers and prompt logs are AES-GCM sealed with purpose-bound associated data under the non-exportable Android Keystore key (`KeystoreSealer`); copied files reveal neither secrets, answers nor titles. `SealedText` caches opened study/prompt texts; `QueueDatabase` decrypts only the answer rows requested by an indexed query. Queue indexes reveal equality and counts. Reads at startup, for alarms and for prompt buttons run off the main thread.
  What an earlier version stored (the list with each secret sealed on its own, the queue and the log in plain text) is sealed the first time it is read. An entry whose secret cannot be opened (the Keystore lost its key) is kept as it is, not overwritten.
  The kept questionnaire pages are sealed too (AAD `offline:<file name>`; removing a study while the Keystore fails leaves a mark, naming no study, and the next sync deletes the pages of studies no longer on the phone, `OfflinePages.dropOrphans`), without the value of the form's CSRF field; a page an earlier version kept in plain text is still read and sealed at its next check. Their `/static/` and `/media/` files are encrypted too (AES-256-GCM under a key of their own that is kept sealed, each file bound to its name, its content type sealed beside it, and named by an HMAC of its address with a random key stored only sealed): a study's pictures tell what it is about, and so would a plain hash of their public address. Files an earlier version kept under the plain hash are moved to the new name at the next refresh. What an earlier version kept in plain text (files with their content types, pages) is encrypted once at the next refresh; afterwards nothing in plain text is read. A kept file is handed to the page with `X-Content-Type-Options: nosniff`, and only paths under `/static/` and `/media/` without a step up in any spelling are served (`OfflinePages.servable`).
  A text once read or written sealed is never taken in plain text again (`SealedText`, marker `<key>.migrated`): plain text put in its place reads as unreadable instead of being sealed with the app's key. Should the Keystore fail, a set of codes is not written at all rather than in plain text (only the set of studies to forget is, which is needed exactly then), and the log of the prompts and the receipts are not written over; a text the working Keystore does not open is damaged for good and starts anew.
  The queue's database has no write-ahead log (deleted rows stayed in it despite `secure_delete`), a row filed under another study, module or prompt than its sealed content names is refused, and a filled form above 1 MiB is not kept (the entry says so): a larger row could be written but never read again, and with it the whole queue. The list of studies whose update failed and the ids of closed refusal notices are sealed as well.
  The studies' codes appear nowhere in plain text either: the receipts of all studies are one sealed text, the sets of announced ends, refusals to show and studies to forget are sealed (`SealedSet`), and a kept page's file is named by HMACs of the code and of the module key with a random key stored only sealed. What earlier versions stored under the code (a preference per study, plain sets, pages named by the code's SHA-256) is moved over at the first read; once moved, plain entries of the old kind are not read any more. The notifications of a study carry as tag an HMAC of its code with a random key of the phone, so an app that may read notifications cannot tell the study from it. The one-time address of the first entry after joining goes to the entry screen inside the app's process only, never in the intent Android keeps in the list of recent tasks; "Try again" asks the server for a new one.
  While the stored list of studies cannot be opened (a Keystore fault), nothing is written over it: a study joined meanwhile is kept apart (`studies_sealed_pending`) and joins the list as soon as it opens again, and the start page says that the studies cannot be opened now, with "Try again", instead of "not taking part in a study yet".
  Opening the stored study, the prompt log and the kept page when an entry starts happens off the main thread (`KeystoreSealer` marks each Keystore call for StrictMode).
- **Languages.**
  The survey languages of Askurious: English, German, Spanish, French, Italian, Dutch, Polish, European Portuguese, Russian, Turkish, Simplified Chinese and Arabic (right to left), formal address where the language has it; German addresses the participant with "Sie" throughout (no infinitives such as "Bitte die App aktualisieren"), as the join page of the web app does.
  The words follow the glossary of the web app (`docs/glossar.md` of the Askurious repository): "Kurzbefragung" / "short survey" for a prompt, "Meldung" / "report" for one the participant starts, "Erinnerung" / "reminder" only for the second notification, "Eingangsbefragung" / "entry survey", "Abschlussbefragung" / "exit survey", "die Forschenden" / "the researchers", "Telefon" / "phone"; system permissions are named as Android names them.
  `res/xml/locales_config.xml` lists them for the per-app language setting (Android 13+).
- **The WebView and Google.**
  The questionnaires run in Android System WebView. The app switches off its usage statistics (`android.webkit.WebView.MetricsOptOut` in the manifest) and keeps the questionnaire out of the autofill framework (`importantForAutofill`, no autofill session for the entry). WebView itself still asks Google for autofill predictions of the form (`content-autofill.googleapis.com`, form signatures, no answers) while the phone has an autofill service, and uses Safe Browsing; no API of the WebView switches the predictions off (checked 2026-10-18, AND-10). "About the app" names this.
- **About the app.**
  The (i) in the top bar: what the app stores, the privacy statement (https://askurious.de/privacy#tagebuch), the provider as named in the imprint of askurious.de with a link to it (https://askurious.de/imprint), the copyright, the libraries, and their licence texts on a page of their own (without the hard line breaks of the text files).

## Build and run

Open the folder in Android Studio and press Run, or from a terminal (the Gradle of this project needs Android Studio's JDK):

```
export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
./gradlew testDebugUnitTest assembleDebug
```

Toolchain: Gradle 9.6.0, AGP 9.4.1 (with the compatibility flags of the upgrade assistant in gradle.properties, still `android.newDsl=false`), Kotlin 2.4.21, compileSdk and targetSdk 36, minSdk 26.
The wrapper checks the SHA-256 of the Gradle download (`distributionSha256Sum`). Compose BOM 2026.06.01 is the newest that builds with compileSdk 36 (Compose UI 1.12 from BOM 2026.08.00 on needs compileSdk 37).
Gradle checks the SHA-256 of every dependency against `gradle/verification-metadata.xml`. After changing a dependency, write it again with the tasks of a release:
`./gradlew --write-verification-metadata sha256 help lintDebug lintRelease testDebugUnitTest assembleDebug assembleRelease bundleRelease`, and look at what changed before committing it.
The jars of aapt2 for Linux and macOS are trusted without a checksum (the file was written on Windows), as are sources and javadoc for the IDE.
The QR scanner is ZXing Android Embedded 4.3.0 (in maintenance, no release since 2021) with the decoder `com.google.zxing:core` raised to 3.5.4, its last release; a scanner on CameraX with ML Kit would need Google's ML Kit terms and a new screen, so it stays for now.
Before a store upload, check the versions against a vulnerability database: `osv-scanner scan source --lockfile gradle/verification-metadata.xml` (OSV reads the verification file as the list of all dependencies with their versions). It is run by hand; the repository has no CI.
The network security configuration asks for Certificate Transparency (`<certificateTransparency enabled="true" />`, read from Android 16 on): a certificate counts only when it is in the public logs. No pinning: the servers' certificates change every few weeks.
A release build is shrunk with R8 (`proguard-rules.pro` keeps the WebView bridge `EntryActivity.Bridge`).
Checks: `./gradlew testDebugUnitTest lintDebug`.

A **debug build** talks to `http://127.0.0.1:5080`, the Flask server on the computer (`.venv/bin/python run.py` in the Askurious repository).
Run `adb reverse tcp:5080 tcp:5060` once per start of the emulator, so that its `127.0.0.1:5080` is the computer's: the server answers only under `localhost` while it runs with the development key.
A **release build** talks to `https://askurious.de` for a typed join code (the main address, where the diary studies run for now; `BASE_URL` in app/build.gradle.kts), and to the server a QR code names.

## Trying it on the emulator

1. In Askurious: My surveys › + Diary survey; check the tab "Schedule"; start data collection.
2. In the app: Join study › type the join code from the tab "Schedule".
3. Answer the entry part; the study shows "Starts on …" (or "Day 1 of 14" with the start "on the day of the entry part").
4. To see a prompt at once, set a module's time to a few minutes from now and bring the app to the front again (it syncs when it opens, at most every five minutes).

## App Links

The QR code holds `https://<brand's main address>/j/<code>` (`https://askurious.de/j/<code>`, `https://polltergeist.de/j/<code>`: the server runs the diary on the main address, `DIARY_ON_MAIN_ADDRESS`). All four servers of `KNOWN_SERVERS` are App Link hosts (`askurious.de`, `ask.askurious.de`, `polltergeist.de`, `ask.polltergeist.de`); each serves `/j/` and `/.well-known/assetlinks.json`.
The manifest has one intent filter per host: Android verifies the hosts of one filter together, so one host whose verification fails would cost the others their App Link.
Test join codes (`k7qm2x-t3f9a`, five characters after the hyphen) and personal invitation codes (`k7qm2x-a8c3d9ef`, eight lowercase letters or digits) have one hyphen; the app keeps it.
For the phone to open the app directly, the server must answer `/.well-known/assetlinks.json` with the SHA-256 fingerprint of the signing key: set `DIARY_APP_FINGERPRINTS` on the server (`keytool -list -v -keystore <keystore>`).
Without it the link opens the join page in the browser, which shows the join code.
In the app these links are the deep links of the join screen (`JOIN_LINKS` from `APP_LINK_HOSTS` in `ui/Routes.kt`, the same as the intent filters of the manifest); a new host goes into `KNOWN_SERVERS`, `APP_LINK_HOSTS` and the manifest (`RoutesTest` compares the three). The join screen shows the server as "Provider: Askurious (ask.askurious.de)".

## Release build

A signed release needs the upload key in `keystore.properties` next to this README (never in Git; `.gitignore` keeps it and `*.jks` out). Copy `keystore.properties.example`, make the key once (Android Studio: Build › Generate Signed Bundle, or the `keytool` line in the example) and keep the key file and its passwords safe outside the repository.
Then `./gradlew bundleRelease` gives `app/build/outputs/bundle/release/app-release.aab` for the Play Console. Use Play App Signing: Google keeps the key the app is signed with, the upload key only uploads and can be replaced if it is lost.
Without `keystore.properties` a release build stays unsigned. The SHA-256 fingerprint for `DIARY_APP_FINGERPRINTS` on the server is the one of the app signing key in the Play Console (Setup › App signing), not the upload key's.
`versionCode` comes from the build time (see "Update request"); a build from a source archive or a shallow clone gets a valid, higher code too.

## Certificate pinning (decision 2026-10-18)

No pinning. The servers use Let's Encrypt certificates whose keys are renewed every few months; a pin on the leaf key would lock every installed app out at the next renewal, a pin on the intermediate CA at a change of Let's Encrypt's intermediates or of the CA. TLS stays checked by the platform: release builds allow no cleartext, trust only the system CAs (not user CAs), have no own TrustManager or HostnameVerifier, and abort on an SSL error; every request goes only to the known servers (`KNOWN_SERVERS`). Root, tamper and debugger detection are not needed for a diary without accounts whose answers the server checks (MASVS-RESILIENCE not required). Pinning would be reconsidered with two pins (the current and a spare key, kept offline) and an expiration date in `network_security_config.xml`, once the certificates are managed with a fixed key.

## Not yet

The entry part without a connection. An app for iOS is being developed and is not published yet.

## Open questionnaires and interruptions

The home screen offers still-open scheduled questionnaires independently of notification permissions; opened
notifications are not counted as completed answers. Confirmed prompt keys and study contact are provided by the
diary API. Study details retain the purpose, contact, period and participation controls.

Removal warns about unsent answers as well as loss of access, and offers transferring answers first. A transfer
view shows individual outstanding answers, last attempts and the last twenty server confirmations per study.
Confirmation metadata is encrypted with the same Keystore mechanism as the existing local study/answer stores.
Headers grow with system text size, dialogs scroll (also every confirmation, `DialogText`) and actions wrap. A repeated button names its module and study for TalkBack and Voice Access ("Answer short survey: “Mood” in the study “…”"). Native palette roles enforce readable text
and controls; the study's existing fixed/automatic palette choice and shape are retained.

A retained application-context WebView preserves live input across Activity recreation. Ordinary form fields
also use a bounded Android saved-state draft; unsubmitted files, recordings and drawings cannot reliably be
recovered after process termination. When the system ends the app's process in the background, the entry's session
cookie has been written to disk first (`onSaveInstanceState`), so the entry address opens the same entry on its current
page again (the server keeps the page; it accepts the address again only in the browser that opened it, or within two
minutes); restored answers fire `input` and `change`, so that fields shown by display logic and counters follow them.
Closing changed input asks first. The secure origin/main-frame message
channel remains in use for drafts and completion. A draft is kept as strictly written JSON and goes back into the page
only as a string for `JSON.parse` (`EntryActivity.draftLiteral`), never as code; on a WebView too old for the message
channel the online page's fallback bridge takes no drafts. Microphone/location rights are requested only by questions
from the configured known server, with no background recording/location permission; the notice after a refusal names the
permission refused (microphone or location). An `<input type=file>` on a page of the study's server (the file alternative of a
voice question, the element "Datei hochladen" with photos and PDF files) opens the phone's file picker
(`onShowFileChooser`, not on the kept page); for an input that accepts images the camera is offered beside it, and with
`capture` the camera alone (`ui/CameraShot.kt`). The camera app writes into a new file of the app's cache, shared only
through the provider `<app id>.shots` (not exported, a grant per photo); only that file goes to the page, everything
picked from other apps is checked by `PickedFiles`, and shots are removed a day later. The app needs no camera
permission of its own. The WebView reads the picked file itself, so `allowFileAccess` and `allowContentAccess` stay off. About/privacy texts explain
local drafts and transfer metadata in all twelve languages.

Debug uses loopback port 5080 because WebView blocks SIP port 5060. Forward `adb reverse tcp:5080 tcp:5060` to
Flask's unchanged server port. `UiInstrumentation` checks dirty close, Activity recreation and saved-state
recovery using synthetic local fixtures; no participant data or external service is needed. The phase
`offline-entry` (`adb shell am instrument -w -e phase offline-entry <app id>.test/de.askurious.app.test.UiInstrumentation`,
without `adb reverse`) opens a kept page without a connection, checks that its form renders and its answer is queued, and
that the entry's start reads no store on the main thread (StrictMode).

## Licence

Copyright (c) 2026 RWTH Aachen University. Authors: Philipp Brauner, Ralf Philipsen.
RWTH Aachen University holds the rights in the code (§ 69b UrhG); the app is developed by the [Chair of Communication Science](https://www.comm.rwth-aachen.de).
It licenses the code under the European Union Public Licence 1.2 ([LICENSE](LICENSE), SPDX `EUPL-1.2`; the official German text in [LICENSE.de.txt](LICENSE.de.txt)); the files of others listed at the top of LICENSE keep their own licences.
The names and logos of Askurious and POLLtergeist are not licensed under the EUPL.
The libraries, the font and their licences: [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md); the Gradle wrapper files (`gradlew`, `gradlew.bat`, `gradle/wrapper/`) are under the Apache License 2.0.

Contributions: [CONTRIBUTING.md](CONTRIBUTING.md); code of conduct: [CODE_OF_CONDUCT.md](CODE_OF_CONDUCT.md); security issues: [SECURITY.md](SECURITY.md).
To cite the app in research, cite Askurious and name the app: [How to cite](https://github.com/askurious/askurious#how-to-cite).
