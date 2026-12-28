# Isolated Telegram checkout

This branch targets the test bot and the Android Preview package only. The invoice balance is simulated and the QR code points at a placeholder subscription. Emergency access is a live, quota-limited service. Never collect payment against a test invoice.

## Build and verification

1. Run `python -m unittest test_payment_review.ReviewTests test_identity.IdentityTests` from the backend directory.
2. Deploy `shop_identity.py` and `preview_shop.py` to the isolated preview API directory. Keep its credentials and SQLite database in place. Restart only `sv-preview`.
3. In the staging directory on the test bot host run `python3 stage_mirza.py` followed by `python3 clone_preview.py`. The first step copies the existing PHP bot without its configuration. The second generates a CLI-only worker with the test database and simulated service delivery. Lint the generated PHP files before restarting `sv-testbot`. Back up the previous generated directory and staging scripts first.
4. Confirm the direct path from subscription purchase to plan, username, password and invoice. Check cancellation, duplicate usernames, invalid passwords and multiple taps. The private QR receipt contains a spoiler with the chosen password. Telegram spoilers do not encrypt chat history. Only use a unique password for this app. The input message is deleted on a best-effort basis. Pending checkout data is sealed for up to 30 minutes and removed on cancellation or delivery.
5. Test login on a signed-out device. A one-time ticket travels in the URL fragment. It expires in five minutes and a new ticket replaces it. Existing sessions are never silently replaced. Issue a new link through service management after installing the app.

## APK cache

The timer runs `cache_universal.py` every six hours and verifies the stable GitHub asset name, length and SHA-256 before switching metadata. A Telegram file ID belongs to one bot and one release digest. For files over the hosted upload limit, prime the cache from a trusted Telegram account after checking the APK signing certificate and digest on the upload device.

For a single upload put the operator's numeric Telegram ID in the root-managed, bot-readable `/var/cache/sv-testbot/prime` for at most 15 minutes. Send the original APK directly to the test bot, verify receipt and remove the marker. File name and length are sanity checks only. The server cannot verify the bytes Telegram receives through this method. Until primed, a newer release uses the verified GitHub download URL. Never authorize a customer as the operator.

The optional QA file uses a separate root-managed `qa` allowlist containing the single tester ID, a `preview.json` with the signed preview's name and size, and a separate Telegram file ID. Never serve a preview file as the stable build.

## Rollback

Stop the preview bot, restore the previous generated tree and staging files and the previous two API modules. Restart the preview API and bot. Stop and disable `sv-preview-apk.timer` if reverting the cache. Leave the production bot and its databases untouched. Test device logout revokes the local verification proof. No destructive schema migration is necessary.
