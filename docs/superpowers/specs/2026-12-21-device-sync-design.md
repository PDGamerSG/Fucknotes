# Device sync

## Status

Direction chosen by the owner on 2026-12-21: Google sign-in only, storage in each user's own Google
Drive, a view-only desktop app first.

## Goal

Every note on every device of one Google account. Edit on one, see it on the others within seconds
while they are open, and see which devices are connected.

## Why Drive and not a database

Measured from the owner's Mac, a round trip takes about 0.3 s to either Google Drive or Neon, so a
free Neon instance would not make a change arrive sooner; how often a device asks does. Neon's free
plan also shares 1 GB between all users, sleeps after five idle minutes, and needs a server of ours
in front of it, because an app cannot be trusted with a database login. In Drive each user has
their own space and nobody but them can read it. The engine only knows `RemoteStore`, so another
backend, or a push channel beside Drive, can be added without touching it.

## Private use

The app is for the owner only and is not published. The Google project stays in Testing mode, so
only accounts on its test user list can sign in, and Google ends each sign-in after seven days.
When that happens the apps must keep every note, say "Sign in again", and carry on with whatever
changed in the meantime once the same account is back.

## Remote layout

Everything sits in the app's hidden Drive folder (`appDataFolder`, scope `drive.appdata`). State is
carried by file names, so one listing shows what changed without opening anything:

- `note.<uid>.<rev>` and `folder.<uid>.<rev>`: one immutable version, gzip JSON (`Revision`).
  A trailing `.del` marks an item deleted for good.
- `blob.<sha256>`: a picture or recording, named by its contents, uploaded once.
- `device.<id>`: one per device; the description holds name, platform and last contact.

## Rules

- A change is written as a new file naming its ancestors; then the file it replaces is deleted.
  Drive has no compare-and-set, so overwriting in place could lose an edit silently.
- Two versions that do not descend from each other are a conflict. If only one side changed what
  is written, that side's writing is kept and the newer shelf placement (folder, archive, tags,
  order) wins. If both changed the writing, both are kept: one under the note, the other as a new
  note titled "… (from <device>)". The copy's uid is derived from the version it came from, so
  devices that resolve the same conflict at once make one copy, not two.
- An edit beats a permanent deletion made elsewhere. A note that is merely missing from a
  device is fetched again; only a deletion the user made spreads.
- An edit made while a sync is writing, or a note open with unsaved changes, is never
  overwritten: local writes are compare-and-set on the item's stamp.
- A locked note that was never synced stays on its device. A synced note that is locked later
  stays synced, with its lock. The lock controls access in the app; it is not encryption.

## Timing

While an app is open it asks Drive for news every two seconds, or every five once nothing has
changed for two minutes. Each time it makes two small requests at once: the change feed, which is
complete but was measured running one to three seconds late, and a listing of files created in the
last minute, which shows a new version at once. Local edits go up 0.6 s after the last one, or
every ten seconds during continuous writing. Android does one last pass when it goes to the
background. Nothing runs while the app is closed.

`LiveDriveCheck` in the `:sync` tests measures this against the real Drive when given a token.

## Known limits

- A device that stays closed gets changes when it is next opened.
- Pictures of deleted notes stay in the hidden folder.
- Two people writing on the same notebook at the same moment get a second copy, not merged ink.
- No iPhone or iPad app.
