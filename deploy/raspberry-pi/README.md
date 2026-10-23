# Pi deployment templates — not installed or runtime-verified yet

Two independent processes: `agro-pico` owns USB/acquisition SQLite, `agro-site` reads that archive **read-only** and owns its separate API SQLite. The API never runs the simulator when `SITE_DATA_SOURCE=device`. `Wants`, not `Requires`, lets the API remain available with old/stale data during receiver maintenance.

Before enabling on the actual Pi:

1. Install Raspberry Pi OS and official Pico MicroPython, verify real sensor wiring/calibration and `machine.unique_id().hex()`. Use a stable `/dev/serial/by-id/...` path, not the first enumerated USB port.
2. Deploy checkout to `/opt/agroai`. Create a non-root `agroai` system user/group, add only the receiver to `dialout`; create `/var/lib/agroai` owned by agroai, mode 0700. Do not use `chmod 777` or run the whole stack as root.
3. Create the two Python 3.11+ venvs. Install `server/pico_receiver/requirements.txt` into its own venv. Install `server/site_simulator/requirements.txt` and editable `server/pico_receiver` into the API venv. The API archive reader itself does not require pyserial.
4. Copy `pico.env.example` to `/etc/agroai/pico.env`, replace both placeholders, and keep 0600 root-owned. Source and both DB paths are explicit. Never point `SITE_API_DB` at the simulator or acquisition DB. Pairing/Bearer/Cloudflare/Firebase secrets are not part of the template.
5. Verify `timedatectl show -p NTPSynchronized` reports `yes`. The time-sync target is ordering only, not proof of synchronized UTC; configure the OS time-wait service as appropriate. Host receipt time is used, not a fictional Pico RTC.
6. Copy units to `/etc/systemd/system`, run `systemd-analyze verify` on the real OS, `systemctl daemon-reload`, then enable/start agro-pico and agro-site. API startup may retry until the first acquisition DB is created; the receiver can run without a connected Pico and must not invent samples.
7. Check journals, unplug/replug, stop/start receiver/API and reboot Pi. API credentials and original sample times/history must survive; stale data must never become current just because a service restarted. Check long USB power stability separately.

Local enrollment, executed as the service user: from `/opt/agroai/server/site_simulator`, `.venv/bin/python -m agro_site.access --db /var/lib/agroai/device-api.sqlite3 code`. Enter its short code only into the app configured for the same source/board/URL. Simulator scenario CLI is rejected for this DB.

Android debug build: `-PsiteSource=device -PsiteBoardId=YOUR_BOARD_ID_HEX -PsiteApiBaseUrl=https://YOUR_HOST`. All three are non-secret configuration, not credentials. Blank URL still explicitly selects the demo; errors never switch to it.

The API binds loopback only. Put authenticated HTTPS Cloudflare in front; do not open router ports or trust proxy headers from `*`. No Cloudflare autostart unit is provided for an ephemeral Quick Tunnel: a stable hostname/domain and proper tunnel lifecycle must be configured separately.

Device/fixture thresholds are deliberately **not** the simulator's test rules. Without `SITE_DEVICE_POLICY`, event evaluation/FCM stay disabled. For explicit rules, see [operator policy](../../server/site_simulator/DEVICE_EVENTS.md). `device-policy.example.json` enables only a USB availability watchdog, with push off and a board placeholder that must be replaced; it contains **no** agricultural thresholds or calibration defaults.

Optional FCM: after policy validation, set `push_enabled=true`, configure Firebase and install `agro-site-push.conf.example` as the API service's drop-in. `LoadCredential` exposes the root-owned private key to that service at runtime; the key must never enter the checkout, environment value, chat or APK. The example contains only a file path. Fixture mode never initializes FCM even if a key path/push-enabled policy is present. Changing server push opt-in requires restart; disabling cancels unsent outbox rows, without deleting readings/events/credentials. Already submitted messages cannot be recalled.

Hardware, time sync, systemd credentials/sandbox permissions and runtime startup have not been verified on a Pi yet; these are preparation templates, not deployment evidence.

## Pair backup and restore

[Local SQLite pair CLI](../../server/site_simulator/BACKUP.md) snapshots API first, acquisition second, includes WAL via the SQLite backup API and validates archive/cursor/ledger/policy. Run from the API venv as the service user; use a private backup parent, preferably a separate encrypted volume. Ensure policy read permission for agroai (e.g. root:agroai 0640). Do not include the Firebase key, tunnel token or environment files in the bundle, and never upload it to the public model bucket.

Restore never overwrites live paths. It produces a NEW directory with both databases, revokes old API grants by default, cancels pending/inflight deliveries and persists a push review guard. Explicit `--preserve-access` accepts point-in-time rollback of grants/revocations; it still cannot bypass push review. Configure both services to the restored paths, get a new fresh frame/catch-up, then run the local `approve` command with its restore ID. It requires post-restore high-water progress and a fresh receiver. Only then restart the API/configure push/phone consent. Never run original and restored site instances simultaneously.

No backup timer/rotation/offsite encryption is installed by these templates. POSIX permissions, directory fsync and real Pi/SD power-loss recovery are still unverified; current executable evidence is from isolated Windows fixtures, not the working site DB.

For credentials created before the Pi arrives, the optional [Windows R2 credential helper](../../tools/backup/README.md) stores S3 credentials and the separate operator token with CurrentUser DPAPI and user-only ACLs outside Git/OneDrive. It does not contact R2 or configure backups. Its DPAPI files are Windows-profile-bound, NOT ready-to-copy Pi environment files; a controlled SSH transfer/Linux 0600 setup is a later step.

An explicitly authorised [fixture-only restic/R2 encrypted roundtrip](../../docs/plans/current/verification-2026-10-23-restic-r2.md) passed on Windows, including download/pair restore and wrong-password rejection. The retained `fixture-restic-drill/...` repository is NOT production. No Pi timer, production upload, retention/prune, or Linux credential transfer was enabled; do not treat that evidence as hardware/SD power-loss or independent recovery-password readback.
