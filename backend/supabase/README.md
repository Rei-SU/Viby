# Supabase backend for Ondavi accounts

This directory contains the database migrations, local configuration, and
Edge Functions for Ondavi's optional account and sync features. Desktop and
Android share the same [account record fixtures](../contracts/account-wire/).

Libraries are stored on the device. Signing in mirrors supported records to
Supabase so devices on one account can converge on the same data. Supabase
encrypts those records at rest, and the service can read them to support sync.
Playback and the local library are available without an account.

## What is here

| Path | Purpose |
| --- | --- |
| `config.toml` | Local CLI config: API, DB, auth redirects, edge runtime, telemetry off |
| `migrations/20261125052234_sync_records.sql` | `sync_records` table, pull index, RLS, `sync_push` RPC |
| `migrations/20261126220939_playlist_items_clock_clamp.sql` | Per-entry playlist records, backfill, future-clock clamp |
| `migrations/20261126221541_sync_push_accepted_only.sql` | Returns only accepted writes so losing edits are reconciled, not dropped |
| `migrations/20261126231617_prune_sync_tombstones.sql` | Original 90-day server cleanup, superseded by the retention migration |
| `migrations/20261127003126_device_presence.sql` | RLS on `realtime.messages` for the private per-account device channel |
| `migrations/20261127043901_harden_sync_writes.sql` | Per-account commit ordering, validated RPC writes and restricted client grants |
| `migrations/20261128052243_retain_sync_tombstones.sql` | Preserves tombstones for long-offline clients and retires the cleanup function |
| `functions/delete-account/index.ts` | Verifies the caller's JWT, deletes the auth user with the service role |
| `functions/send-email/index.ts` | Auth Send Email hook: verifies Supabase's signature and sends through Resend |
| `functions/auth-open/index.ts` | HTTPS landing page that hands the verified code to `viby://auth/callback` |
| `functions/spotify-resolve/index.ts` | Returns HTTP 410 for older clients. The current app imports public Spotify playlists locally |
| `.gitignore` | Keeps CLI scratch state and local `.env` files out of git |

## Data model

One row per `(user_id, kind, record_id)`:

- `kind` is one of `favorite`, `playlist`, `playlist_track`, `album`, `history`,
  `setting`;
- `record_id` is the track id, playlist id, `playlistId:trackId` for one
  playlist entry, release id, `trackId + ':' + playedAt` for history, or the
  setting key (`audioQuality`, `shuffle`, `repeat`, `autoplay`,
  `discordPresence` only);
- `payload` is the record body as JSON. A `playlist` row is metadata only
  (`id`, `name`, `createdAt`, `updatedAt`); each `playlist_track` carries
  `{ playlistId, track, position }`, so adding or removing one song never
  replaces the whole playlist on other devices. Positions use integer ordering.
- `updated_at` is the client clock in epoch milliseconds (clamped to server time
  plus five minutes), `device_id` is the pushing device, `deleted` marks a
  tombstone, retained until a newer write replaces it or the account is deleted.
- `rev` comes from `sync_rev_seq` and is the pull cursor: clients ask for
  `rev > cursor order by rev asc limit 500`.

Merge rule, enforced identically in the client and in `sync_push`: higher
`updated_at` wins; an equal `updated_at` is broken by the higher `device_id`;
an exact tie is won by the tombstone. `sync_push` takes a JSON array (100 per
batch in normal use, 500 hard ceiling), assigns a fresh `rev` to every row it
actually changes, and returns `(kind, record_id, rev, updated_at)` for the
accepted writes. A per-account transaction lock keeps revisions visible in
commit order. An omitted write stays queued until the client fetches its exact
server record and reconciles the outcome.

Never synced: downloads, cache, session, stream URLs, lyrics.

## Data access and account deletion

Row-level security lets signed-in clients read only their own sync records.
They send changes through `sync_push`. Anonymous clients have no access to sync
records. The apps ship with a publishable key. Keep service credentials in
server-side secret storage and use synthetic accounts for tests and screenshots.

The account deletion function verifies the caller through Supabase Auth.
Deleting the caller's account also removes that account's synced records.

## Deletion and retention

The retention migration keeps deletion markers so devices returning after a
long offline period can reconcile stale changes. A newer intentional write
can restore a record. Account deletion removes its deletion markers.

The app keeps up to 5,000 history entries per device. The server does not enforce
this limit. Removing a local entry at the limit leaves the server's copy
available to other devices.

## Realtime device channel

Devices inside one account see each other through a private Realtime channel,
`account:<userId>:devices`. It stores nothing: Presence carries each device's
snapshot and Broadcast carries commands and instant state updates. The
migration adds two policies on `realtime.messages`, both scoped to
`(select realtime.topic()) = 'account:' || (select auth.uid())::text ||
':devices'` and to the `broadcast`/`presence` extensions. No table publication,
bucket or function is involved.

## Testing changes

Use the shared account fixtures for changes to the sync payload. Run the
desktop account record and sync suites for mapping and merge behavior. Run
the local PostgreSQL test for changes to grants, row-level security, or
migrations. [Desktop test guide](../../docs/desktop/TESTING.md) ·
[PostgreSQL sync migration test](../../docs/desktop/TESTING.md#postgresql-sync-migration-test)
