# Supabase backend for Ondavi accounts

This directory contains the database migrations, local CLI configuration, and
Edge Functions for the optional account and sync feature. The hardened sync
RPC, the PKCE-only auth landing page, and the retired Spotify endpoint were
deployed to project `pnemhyszhbgmhnaudpze` on 2026-11-27. The Send Email
hook, its secret and the Resend key are configured, and `ondavi.space` is
verified in Resend (`send-email` v6 sends as `Ondavi <welcome@ondavi.space>`).
The auth email rate limit is raised for the hook. The remaining manual step —
redirect URLs for Supabase-generated links — is section 4 below.

**Security model.** Records are encrypted at rest by Supabase, and that is all.
The backend can read a user's library. There is no end-to-end encryption in
Ondavi, and no document, comment or UI copy should say there is.

The JSON stores on the device remain authoritative; this backend is a mirror
that lets a second device converge on the same data. With no account signed in,
the app makes no Supabase call at all.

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
  replaces the whole playlist on other devices. Positions are integers today;
  drag-reorder will upgrade them to fractional keys.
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
commit order. Clients can read their own rows through RLS and write through
`sync_push`. An omitted write stays queued until the client fetches its
exact server record and reconciles the outcome.

Never synced: downloads, cache, session, stream URLs, lyrics.

## Manual setup, in order

Run these from the backend/ directory. They are not automated and are not part of
`npm run` or CI.

### 1. Restore or create the project

Restore the existing Ondavi Supabase project from its backup if one exists;
otherwise create a fresh project in the dashboard. Note the project ref (the
subdomain in `https://<ref>.supabase.co`). Keep the database password in a
password manager — it is not needed by the app.

### 2. Link the CLI

```sh
supabase login
supabase link --project-ref <ref>
```

`supabase link` asks for the database password. It writes link state to
`supabase/.temp/`, which is gitignored.

### 3. Apply the migration

Already applied to the hosted project on 2026-11-25; the steps here are for a
fresh project or a restore. It is a manual step; neither the app nor this
repository applies it.

```sh
supabase migration list      # confirms 20261125052234_sync_records is pending
supabase db push             # applies it to the linked project
```

What this creates: `public.sync_rev_seq`, `public.sync_records`, the
`sync_records_pull_idx` index, four RLS policies scoped to `auth.uid()`, and
`public.sync_push(jsonb)`. It is safe to run on an empty project and it does
not touch auth users. Sign-in itself works without the migration; sync does
not.

If you prefer the SQL editor, paste the migration file and run it once.

### 4. Auth redirect URL

Dashboard → Authentication → URL Configuration:

- **Site URL**: the project URL (`https://<ref>.supabase.co`), or
  `http://127.0.0.1:54321` when testing against the local stack. It is only used
  when a request carries no `redirect_to`.
- **Additional Redirect URLs**: add exactly

  ```
  viby://auth/callback
  ```

The app uses PKCE. Magic-link and recovery emails carry `redirect_to` pointing
at that custom scheme, the OS hands the URL to the main process, and the code
is exchanged there — the renderer never sees a token. If the scheme is missing
from this list, Supabase refuses the redirect and the link silently fails.

For local development, `supabase start` serves the same setting from
`config.toml`; the hosted project still needs the entry added by hand.

### 5. Email templates

The built-in SMTP service is deliberately tiny: while **Confirm email** is on it
sends only a couple of messages per hour for the whole project, then returns
`429 over_email_send_rate_limit`. That limit is not adjustable in the project;
connect custom SMTP (section 7), enable the Send Email hook below, or turn
**Confirm email** off for local sync testing (no mail is sent and the hourly
email cap does not apply).

#### Send Email hook with Resend

`send-email` is already deployed with `verify_jwt: false` (the hook signature is
the authentication). Finish the wiring in the dashboard:

1. Create a Resend account and API key. `ondavi.space` is verified in Resend
   (2026-11-26) and the function sends as `Ondavi <welcome@ondavi.space>` by
   default; set `RESEND_FROM` only to override it. `onboarding@resend.dev`
   reaches the Resend account's own mailbox only, so it is not usable for real
   users.
2. Project Settings → Edge Functions → Secrets: add `RESEND_API_KEY` and,
   optionally, `RESEND_FROM` (for example `Ondavi <hello@yourdomain>`).
3. Authentication → Hooks → **Send Email**: create the secret, set the URL to
   `https://pnemhyszhbgmhnaudpze.supabase.co/functions/v1/send-email`, paste the
   same secret into the function environment as `SEND_EMAIL_HOOK_SECRET`
   (the dashboard shows it as `v1,whsec_…`), and enable the hook.
4. Authentication → Rate Limits: raise the email limit now that a hook handles
   delivery.
5. Authentication → URL Configuration: optional for the code flow. If you also
   use Supabase-generated links, add
   `https://pnemhyszhbgmhnaudpze.supabase.co/functions/v1/auth-open` (the HTTPS
   landing page) and keep `viby://auth/callback` as well.

The hook replaces the inbuilt SMTP sender entirely, so the project-wide
couple-per-hour cap no longer applies. The test-address guard still rejects
addresses that look like test accounts.

**Emails carry a numeric code, not a link.** The length is the project's Auth
OTP setting (6–10 digits), and the app accepts any length in that range. The app
verifies it with
`verifyOtp` and moves straight to the signed-in state, so there is no browser
hand-off and no blank page. `auth-open` is still deployed as a fallback landing
page for Supabase-generated links (for example if the hook is disabled); add
`https://pnemhyszhbgmhnaudpze.supabase.co/functions/v1/auth-open` to the redirect
allowlist if you use those links. The code flow itself needs no redirect URL.

Dashboard → Authentication → Email Templates:

- keep `{{ .ConfirmationURL }}` in the sign-up confirmation, magic link and
  recovery templates — replacing it with a hand-built URL drops `redirect_to`
  and breaks the `viby://` hand-off;
- keep **Confirm email** on so sign-up lands in `pending-verification` until the
  address is clicked through;
- magic link and recovery links are single-use and short-lived by default
  (one hour). Raise the OTP expiry only if you also accept the wider window;
- corporate mail scanners sometimes pre-fetch links and burn the one-time code.
  That is a mail-path problem, not a server one: the user just requests another
  link;
- with the local stack, mail is captured by Inbucket at
  `http://127.0.0.1:54324` and nothing leaves the machine.

### 6. Deploy the edge function

Already deployed as `delete-account` version 1 with `verify_jwt: true` on
2026-11-25. To redeploy after a change:

```sh
supabase functions deploy delete-account
```

Deploying needs Docker only for `supabase start`, not for deploy. JWT
verification stays on (`verify_jwt = true` in `config.toml`); the function also
calls `auth.getUser()` on the caller's token before doing anything. It deletes
the auth user with the service role, and `sync_records` follows through the
`on delete cascade` foreign key.

### 7. Environment and secrets

- `SUPABASE_URL`, `SUPABASE_ANON_KEY` and `SUPABASE_SERVICE_ROLE_KEY` are
  injected into the function runtime by Supabase. There is usually nothing to
  set; do not copy them anywhere else.
- The app needs the project URL and the **publishable / anon** key only. Those
  are public by design and belong in the app's own configuration, not in a
  committed `.env`.
- The **service-role key must never appear in this repository**, in the
  renderer, in a log line, or in a bug report. It exists in the function
  environment only. Do not run `supabase db push` with `--debug` against a
  project whose credentials you would not paste into a ticket.
- No telemetry is configured anywhere in this backend.

### 8. Verify by hand

1. With two test users signed in to two clients, push the same `favorite` from
   both with different `updated_at` and confirm the later one survives.
2. `select count(*) from public.sync_records` as anon returns zero rows (RLS),
   and returns only that user's rows when run with a user JWT.
3. Call `sync_push` with a known batch and confirm the returned revs match the
   rows, then a pull with `rev > <max returned>` returns nothing new.
4. `POST` the delete-account function with no `Authorization` header → `401`;
   with a valid token → `{ "deleted": true }`, and the user's `sync_records`
   rows are gone.

## Optional housekeeping

The server retains tombstones so a desktop or Android client that reconnects
after a long offline period can pull the deletion and reconcile rejected
writes against it. A genuinely newer write can restore the record under
the usual merge rule. Deleting the account removes its tombstones.

Before applying the retention migration, pause any existing
`viby-prune-tombstones` cron job and let an in-flight call finish. After
migration, the service-role function remains available and returns zero for
existing callers. The migration preserves tombstones that are still present.
Recovering rows pruned earlier requires a separate source with the deleted
rows and their original versions.

History is capped at 5,000 entries per device in the app. The server stores
what it is given and does not enforce that cap, so a client that ignores it can
store more. A play the local cap evicts is not turned into a tombstone: it
stays on the server and on devices that have not hit the cap.

## Realtime device channel

Devices inside one account see each other through a private Realtime channel,
`account:<userId>:devices`. It stores nothing: Presence carries each device's
snapshot and Broadcast carries commands and instant state updates. The
migration adds two policies on `realtime.messages`, both scoped to
`(select realtime.topic()) = 'account:' || (select auth.uid())::text ||
':devices'` and to the `broadcast`/`presence` extensions. No table publication,
bucket or function is involved.

Dashboard note: private channels are authorized by those policies. If you also
want to forbid the project's public (non-RLS) channels entirely, turn off
"Allow public access" under Realtime Settings; the app only uses private
channels, so either setting works for it.

## Known gaps

- Sign-in, OTP delivery from `welcome@ondavi.space`, history/playlist sync,
  per-account roots, account isolation, and macOS session relaunch have been
  verified live. The updated handoff also has a local renderer check. The
  live two-device pass is in `TESTING.md`.
- `playlist_track.position` is an integer until drag-reorder ships.
- Local `supabase start` was not run while authoring this; `config.toml` covers
  what the CLI needs for this project but omits unrelated defaults.
- No server-side history cap.
- Delete-account is the only Edge Function that uses the service role.
- Supabase's hosted leaked-password check requires Pro or higher. The
  production project currently uses Free.
